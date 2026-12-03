package com.better.alarm.plexamp

import kotlinx.serialization.Serializable

enum class PlexConnectionMode {
  DIRECT,
  PLEX_TV
}

@Serializable
data class PlexServerConfig(
    val mode: PlexConnectionMode = PlexConnectionMode.DIRECT,
    val serverUrl: String = "",
    val plexToken: String = "",
    val serverName: String = "",
    val candidateUrls: List<String> = emptyList(),
) {
  val isValid: Boolean
    get() = (serverUrl.isNotBlank() || candidateUrls.isNotEmpty()) && plexToken.isNotBlank()
}

data class PlexPlaylist(
    val title: String,
    val key: String,
    val compositeKey: String = "",
    val durationInMillis: Long = 0,
)

data class PlexServerResource(
    val name: String,
    val publicAddress: String = "",
    val accessToken: String = "",
    val connections: List<String> = emptyList(),
)

data class PlexPinResponse(
    val id: Long,
    val code: String,
    val authToken: String? = null,
)
