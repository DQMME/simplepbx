package dev.simplepbx.asterisk

import dev.simplepbx.config.AppConfig
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.security.AuthService
import dev.simplepbx.security.createRequireAuthPlugin
import dev.simplepbx.security.resolveAuth
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.server.application.install
import io.ktor.server.routing.Route
import io.ktor.server.routing.route
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicInteger

class SipWebSocketProxy(
    private val config: AppConfig,
    private val authService: AuthService,
    private val db: DatabaseFactory,
) {
    private val logger = LoggerFactory.getLogger(SipWebSocketProxy::class.java)
    private val activeConnections = AtomicInteger(0)
    private val client = HttpClient(CIO) {
        install(io.ktor.client.plugins.websocket.WebSockets) {
            maxFrameSize = 65_536L
            pingIntervalMillis = 20_000L
        }
    }

    fun register(route: Route) {
        route.route("/ws/sip") {
            install(createRequireAuthPlugin(authService, db, config, respondPlain401 = true))
            webSocket(protocol = "sip") {
                val principal = call.resolveAuth(authService, db)
                if (principal == null) {
                    close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Unauthorized"))
                    return@webSocket
                }
                if (activeConnections.incrementAndGet() > MAX_CONCURRENT_SIP_WS) {
                    activeConnections.decrementAndGet()
                    close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "Too many SIP WebSocket sessions"))
                    return@webSocket
                }

                val downstream = this
                try {
                    client.webSocket(
                        method = HttpMethod.Get,
                        host = config.asteriskHttpHost,
                        port = config.asteriskHttpPort,
                        path = "/ws",
                        request = {
                            header(HttpHeaders.SecWebSocketProtocol, "sip")
                        },
                    ) {
                        val upstream = this

                        coroutineScope {
                            val done = CompletableDeferred<Unit>()
                            val upToDown = launch {
                                var closeReason = CloseReason(CloseReason.Codes.NORMAL, "Upstream closed")
                                try {
                                    for (frame in upstream.incoming) {
                                        when (frame) {
                                            is Frame.Text, is Frame.Binary -> downstream.send(frame.copy())
                                            is Frame.Close -> {
                                                closeReason = frame.readReason() ?: closeReason
                                                break
                                            }
                                            else -> Unit
                                        }
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    logger.debug("SIP WS upstream->downstream ended: {}", e.message)
                                } finally {
                                    done.complete(Unit)
                                    runCatching { downstream.close(closeReason) }
                                }
                            }

                            val downToUp = launch {
                                var closeReason = CloseReason(CloseReason.Codes.NORMAL, "Client closed")
                                try {
                                    for (frame in downstream.incoming) {
                                        when (frame) {
                                            is Frame.Text, is Frame.Binary -> upstream.send(frame.copy())
                                            is Frame.Close -> {
                                                closeReason = frame.readReason() ?: closeReason
                                                break
                                            }
                                            else -> Unit
                                        }
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    logger.debug("SIP WS downstream->upstream ended: {}", e.message)
                                } finally {
                                    done.complete(Unit)
                                    runCatching { upstream.close(closeReason) }
                                }
                            }

                            try {
                                done.await()
                            } finally {
                                upToDown.cancel()
                                downToUp.cancel()
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.warn("SIP WebSocket proxy failed for user {}: {}", principal.username, e.message)
                    runCatching {
                        close(CloseReason(CloseReason.Codes.INTERNAL_ERROR, "Asterisk WebSocket unavailable"))
                    }
                } finally {
                    activeConnections.decrementAndGet()
                }
            }
        }
    }

    fun close() {
        runCatching { client.close() }
    }

    companion object {
        private const val MAX_CONCURRENT_SIP_WS = 16
    }
}
