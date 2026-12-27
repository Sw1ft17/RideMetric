package com.leantrack.crew

import kotlinx.serialization.Serializable

/** Realtime broadcast payload sent by each rider in a Crew Up room. */
@Serializable
data class CrewTelemetryPacket(
    val riderId: String,
    val name: String,
    val lat: Double? = null,
    val lon: Double? = null,
    val bearing: Float? = null,
    val speedKmh: Int = 0,
    val leanDeg: Float = 0f,
    val timestampMs: Long = System.currentTimeMillis(),
    val pinLat: Double? = null,
    val pinLon: Double? = null,
    val pinAtMs: Long = 0L,
    /** Sent only by the crew host: who may not pin, and pins the host removed. */
    val blocked: List<String>? = null,
    val cleared: Map<String, Long>? = null
)

/** Realtime presence payload tracked while a rider is connected to a room. */
@Serializable
data class CrewPresenceState(
    val riderId: String,
    val name: String,
    val joinedAtMs: Long = System.currentTimeMillis(),
    val accent: Int? = null,
    val photo: String? = null,
    val host: Boolean = false
)

enum class CrewConnectionStatus {
    IDLE,
    NOT_CONFIGURED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR
}

data class CrewRider(
    val riderId: String,
    val name: String,
    val lat: Double? = null,
    val lon: Double? = null,
    val bearing: Float? = null,
    val speedKmh: Int = 0,
    val leanDeg: Float = 0f,
    val lastSeenMs: Long = System.currentTimeMillis(),
    val isSelf: Boolean = false,
    val pinLat: Double? = null,
    val pinLon: Double? = null,
    val pinAtMs: Long = 0L
)

data class CrewUiState(
    val configured: Boolean = false,
    val status: CrewConnectionStatus = CrewConnectionStatus.IDLE,
    val roomCode: String = "",
    val riderName: String = "Rider",
    val statusMessage: String = "Optional multiplayer via Supabase Realtime",
    val riders: List<CrewRider> = emptyList(),
    val lost: List<LostRider> = emptyList(),
    val hasLocalGps: Boolean = false,
    val hostId: String? = null,
    val blocked: Set<String> = emptySet()
)
