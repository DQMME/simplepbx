package dev.simplepbx.domain

import kotlinx.serialization.Serializable

@Serializable
enum class DestinationType {
    EXTENSION,
    RING_GROUP,
    IVR,
    QUEUE,
    VOICEMAIL,
    CONFERENCE,
    TIME_CONDITION,
    ANNOUNCEMENT,
    EXTERNAL,
    HANGUP,
    BUSY,
}

@Serializable
data class Destination(
    val type: DestinationType,
    val id: Int? = null,
    val value: String? = null,
)
