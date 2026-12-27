package dev.simplepbx.domain

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class ApiErrorBody(
    val code: String,
    val message: String,
    val details: JsonElement? = null,
)

@Serializable
data class ApiErrorResponse(
    val error: ApiErrorBody,
)

open class ApiException(
    val status: HttpStatusCode,
    val code: String,
    override val message: String,
    val details: JsonElement? = null,
) : RuntimeException(message) {
    class BadRequest(message: String, code: String = "BAD_REQUEST", details: JsonElement? = null) :
        ApiException(HttpStatusCode.BadRequest, code, message, details)

    class Unauthorized(message: String = "Authentication required", code: String = "UNAUTHORIZED") :
        ApiException(HttpStatusCode.Unauthorized, code, message)

    class Forbidden(message: String = "Forbidden", code: String = "FORBIDDEN", details: JsonElement? = null) :
        ApiException(HttpStatusCode.Forbidden, code, message, details)

    class NotFound(message: String = "Resource not found", code: String = "NOT_FOUND") :
        ApiException(HttpStatusCode.NotFound, code, message)

    class Conflict(message: String, code: String = "CONFLICT", details: JsonElement? = null) :
        ApiException(HttpStatusCode.Conflict, code, message, details)

    class TooManyRequests(message: String = "Too many requests", code: String = "RATE_LIMITED") :
        ApiException(HttpStatusCode.TooManyRequests, code, message)

    class PayloadTooLarge(message: String = "Payload too large", code: String = "PAYLOAD_TOO_LARGE") :
        ApiException(HttpStatusCode.PayloadTooLarge, code, message)

    class ServiceUnavailable(message: String, code: String = "SERVICE_UNAVAILABLE") :
        ApiException(HttpStatusCode.ServiceUnavailable, code, message)
}
