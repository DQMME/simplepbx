package dev.simplepbx.asterisk

import dev.simplepbx.domain.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.slf4j.LoggerFactory
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

interface AmiGateway : Closeable {
    val connected: StateFlow<Boolean>
    val events: SharedFlow<AmiMessage>
    suspend fun sendAction(action: String, fields: Map<String, String> = emptyMap(), timeoutMs: Long = 10_000L): AmiMessage
    suspend fun sendListAction(action: String, fields: Map<String, String> = emptyMap(), timeoutMs: Long = 15_000L): List<AmiMessage>
    suspend fun sendCommand(command: String, timeoutMs: Long = 10_000L): String
}

class NoopAmiGateway : AmiGateway {
    private val _connected = MutableStateFlow(false)
    override val connected: StateFlow<Boolean> = _connected.asStateFlow()
    private val _events = MutableSharedFlow<AmiMessage>(extraBufferCapacity = 16)
    override val events: SharedFlow<AmiMessage> = _events.asSharedFlow()

    override suspend fun sendAction(action: String, fields: Map<String, String>, timeoutMs: Long): AmiMessage =
        throw ApiException.ServiceUnavailable("AMI is disabled")

    override suspend fun sendListAction(action: String, fields: Map<String, String>, timeoutMs: Long): List<AmiMessage> =
        emptyList()

    override suspend fun sendCommand(command: String, timeoutMs: Long): String =
        throw ApiException.ServiceUnavailable("AMI is disabled")

    override fun close() = Unit
}

class AmiClient(
    private val host: String,
    private val port: Int,
    private val username: String,
    private val secret: String,
    private val enabled: Boolean = true,
) : AmiGateway {
    private val logger = LoggerFactory.getLogger(AmiClient::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()
    private val closing = AtomicBoolean(false)
    private val _connected = MutableStateFlow(false)
    override val connected: StateFlow<Boolean> = _connected.asStateFlow()

    // Dedicated large buffer so CDR events are never silently dropped on bursts
    private val _events = MutableSharedFlow<AmiMessage>(extraBufferCapacity = 2048)
    override val events: SharedFlow<AmiMessage> = _events.asSharedFlow()

    private val pendingSingle = ConcurrentHashMap<String, CompletableDeferred<AmiMessage>>()
    private val pendingLists = ConcurrentHashMap<String, PendingListRequest>()

    @Volatile
    private var currentSocket: Socket? = null

    @Volatile
    private var currentWriter: BufferedWriter? = null

    private var loopJob: Job? = null

    private class PendingListRequest(
        val items: CopyOnWriteArrayList<AmiMessage> = CopyOnWriteArrayList(),
        val deferred: CompletableDeferred<List<AmiMessage>> = CompletableDeferred(),
    )

    fun start() {
        if (!enabled) {
            logger.info("AMI client disabled by configuration")
            return
        }
        if (loopJob != null) return
        loopJob = scope.launch {
            var backoffMs = 1_000L
            while (isActive && !closing.get()) {
                try {
                    runConnectionSession()
                    backoffMs = 1_000L
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!closing.get()) {
                        logger.warn("AMI connection to {}:{} failed: {} (retry in {} ms)", host, port, e.message, backoffMs)
                    }
                } finally {
                    _connected.value = false
                    failPending("AMI disconnected")
                    closeSocketQuietly()
                }
                if (!isActive || closing.get()) break
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
            }
        }
    }

    private suspend fun runConnectionSession() {
        val socket = Socket()
        socket.connect(InetSocketAddress(host, port), 5_000)
        socket.tcpNoDelay = true
        socket.soTimeout = 45_000
        currentSocket = socket

        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
        val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))
        currentWriter = writer

        val greeting = reader.readLine()
            ?: throw IllegalStateException("AMI server closed connection before greeting")
        logger.info("Connected to AMI {}:{} ({})", host, port, greeting.trim())

        val readerJob = scope.launch {
            readLoop(reader)
        }

        try {
            val loginResp = sendActionInternal(
                "Login",
                mapOf("Username" to username, "Secret" to secret),
                timeoutMs = 10_000L,
            )
            if (!loginResp.isSuccess) {
                throw IllegalStateException("AMI login rejected: ${loginResp.message ?: "unknown error"}")
            }
            _connected.value = true
            logger.info("AMI authenticated as {}", username)

            val pingJob = scope.launch {
                while (isActive && !closing.get()) {
                    delay(20_000L)
                    runCatching { sendActionInternal("Ping", emptyMap(), timeoutMs = 10_000L) }
                        .onFailure {
                            if (!closing.get()) logger.warn("AMI ping failed: {}", it.message)
                            closeSocketQuietly()
                        }
                }
            }
            try {
                readerJob.join()
            } finally {
                pingJob.cancel()
            }
        } finally {
            readerJob.cancel()
        }
    }

    private suspend fun readLoop(reader: BufferedReader) {
        val frameLines = mutableListOf<String>()
        while (scope.isActive && !closing.get()) {
            val line = try {
                withContext(Dispatchers.IO) { reader.readLine() }
            } catch (e: SocketException) {
                if (closing.get()) break
                throw e
            } catch (e: IOException) {
                if (closing.get()) break
                throw e
            } ?: break
            if (line.isEmpty()) {
                if (frameLines.isNotEmpty()) {
                    val msg = AmiProtocol.parseFrame(frameLines)
                    frameLines.clear()
                    if (msg != null) {
                        dispatchMessage(msg)
                    }
                }
            } else {
                frameLines.add(line)
            }
        }
    }

    private fun dispatchMessage(msg: AmiMessage) {
        val actionId = msg.actionId
        if (actionId != null) {
            val listReq = pendingLists[actionId]
            if (listReq != null) {
                if (msg.event != null) {
                    if (msg.isEventListEnd) {
                        pendingLists.remove(actionId)
                        listReq.deferred.complete(listReq.items.toList())
                    } else {
                        listReq.items.add(msg)
                    }
                    return
                }
                if (msg.response != null && !msg.isSuccess) {
                    pendingLists.remove(actionId)
                    // Asterisk returns Response: Error with "No objects found" / "No active conferences." for empty lists
                    val text = msg.message.orEmpty()
                    if (text.contains("No objects found", ignoreCase = true) ||
                        text.contains("No active", ignoreCase = true) ||
                        text.contains("No endpoints found", ignoreCase = true) ||
                        text.contains("No registrations", ignoreCase = true)
                    ) {
                        listReq.deferred.complete(emptyList())
                    } else {
                        listReq.deferred.completeExceptionally(
                            IllegalStateException("AMI list action failed: ${msg.message ?: "Error"}"),
                        )
                    }
                    return
                }
                if (msg.get("EventList").equals("start", ignoreCase = true) || msg.isSuccess) {
                    return
                }
            }
            val single = pendingSingle.remove(actionId)
            if (single != null) {
                single.complete(msg)
                return
            }
        }
        if (msg.event != null) {
            if (!_events.tryEmit(msg)) {
                logger.warn("AMI event buffer full; dropped event {}", msg.event)
            }
        }
    }

    override suspend fun sendAction(action: String, fields: Map<String, String>, timeoutMs: Long): AmiMessage {
        if (!_connected.value) {
            throw ApiException.ServiceUnavailable("Asterisk AMI is not connected")
        }
        return sendActionInternal(action, fields, timeoutMs)
    }

    private suspend fun sendActionInternal(action: String, fields: Map<String, String>, timeoutMs: Long): AmiMessage {
        val actionId = AmiProtocol.nextActionId()
        val deferred = CompletableDeferred<AmiMessage>()
        pendingSingle[actionId] = deferred
        try {
            writeFrame(AmiProtocol.serializeAction(action, fields, actionId))
            return withTimeout(timeoutMs) { deferred.await() }
        } finally {
            pendingSingle.remove(actionId)
        }
    }

    override suspend fun sendListAction(action: String, fields: Map<String, String>, timeoutMs: Long): List<AmiMessage> {
        if (!_connected.value) {
            return emptyList()
        }
        val actionId = AmiProtocol.nextActionId("list")
        val req = PendingListRequest()
        pendingLists[actionId] = req
        try {
            writeFrame(AmiProtocol.serializeAction(action, fields, actionId))
            return withTimeout(timeoutMs) { req.deferred.await() }
        } finally {
            pendingLists.remove(actionId)
        }
    }

    override suspend fun sendCommand(command: String, timeoutMs: Long): String {
        val resp = sendAction("Command", mapOf("Command" to command), timeoutMs)
        if (!resp.isSuccess) {
            throw IllegalStateException("AMI command '$command' failed: ${resp.message ?: resp.commandOutput()}")
        }
        return resp.commandOutput()
    }

    private suspend fun writeFrame(payload: String) {
        writeMutex.withLock {
            val writer = currentWriter ?: throw ApiException.ServiceUnavailable("Asterisk AMI stream unavailable")
            withContext(Dispatchers.IO) {
                writer.write(payload)
                writer.flush()
            }
        }
    }

    private fun failPending(reason: String) {
        val ex = IllegalStateException(reason)
        pendingSingle.values.forEach { it.completeExceptionally(ex) }
        pendingSingle.clear()
        pendingLists.values.forEach { it.deferred.completeExceptionally(ex) }
        pendingLists.clear()
    }

    private fun closeSocketQuietly() {
        runCatching { currentWriter?.close() }
        runCatching { currentSocket?.close() }
        currentWriter = null
        currentSocket = null
    }

    override fun close() {
        closing.set(true)
        runCatching {
            if (_connected.value) {
                runBlocking {
                    writeMutex.withLock {
                        currentWriter?.let { w ->
                            w.write(AmiProtocol.serializeAction("Logoff"))
                            w.flush()
                        }
                    }
                }
            }
        }
        closeSocketQuietly()
        scope.cancel()
    }
}
