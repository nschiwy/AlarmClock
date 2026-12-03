package com.better.alarm.plexamp

import android.util.Xml
import com.better.alarm.logger.Logger
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser

class PlexApiClient(private val log: Logger) {

  suspend fun testServerConnection(serverUrl: String, token: String): Result<String> =
      withContext(Dispatchers.IO) {
        runCatching {
          val cleanUrl = sanitizeUrl(serverUrl)
          val requestUrl = "$cleanUrl/?X-Plex-Token=$token"
          log.debug { "Testing PMS connection at $cleanUrl" }
          val connection = (URL(requestUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 5000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/xml")
          }

          if (connection.responseCode in 200..299) {
            val stream = connection.inputStream
            val serverName = parseServerFriendlyName(stream) ?: "Plex Media Server"
            connection.disconnect()
            serverName
          } else {
            val code = connection.responseCode
            connection.disconnect()
            throw IllegalStateException("HTTP $code")
          }
        }
      }

  suspend fun fetchPlaylists(serverUrl: String, token: String, timeoutMs: Int = 8000): Result<List<PlexPlaylist>> =
      withContext(Dispatchers.IO) {
        runCatching {
          val cleanUrl = sanitizeUrl(serverUrl)
          val requestUrl = "$cleanUrl/playlists?playlistType=audio&X-Plex-Token=$token"
          log.debug { "Fetching audio playlists from $cleanUrl" }
          val connection = (URL(requestUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            requestMethod = "GET"
            setRequestProperty("Accept", "application/xml")
          }

          if (connection.responseCode in 200..299) {
            val playlists = parsePlaylistsXml(connection.inputStream)
            connection.disconnect()
            playlists
          } else {
            val code = connection.responseCode
            connection.disconnect()
            throw IllegalStateException("Failed to fetch playlists: HTTP $code")
          }
        }
      }

  suspend fun fetchWorkingServerAndPlaylists(
      connections: List<String>,
      token: String
  ): Result<Pair<String, List<PlexPlaylist>>> =
      withContext(Dispatchers.IO) {
        val candidateUrls = mutableListOf<String>()
        for (conn in connections) {
          candidateUrls.add(conn)
          val match = Regex("""https?://(\d+-\d+-\d+-\d+)\.[a-f0-9]+\.plex\.direct:(\d+)""").find(conn)
          if (match != null) {
            val ip = match.groupValues[1].replace("-", ".")
            val port = match.groupValues[2]
            candidateUrls.add("http://$ip:$port")
            candidateUrls.add("https://$ip:$port")
          }
        }

        var lastError: Exception? = null
        for (url in candidateUrls.distinct()) {
          log.debug { "Trying Plex connection candidate: $url" }
          val playlistsResult = fetchPlaylists(url, token, timeoutMs = 2500)
          if (playlistsResult.isSuccess) {
            val playlists = playlistsResult.getOrThrow()
            log.debug { "Successfully connected to working Plex URL: $url (${playlists.size} playlists)" }
            return@withContext Result.success(Pair(url, playlists))
          } else {
            lastError = playlistsResult.exceptionOrNull() as? Exception
          }
        }
        Result.failure(lastError ?: IllegalStateException("Could not connect to any server connection URI"))
      }

  suspend fun fetchPlaylistTrackUrls(
      serverUrl: String,
      token: String,
      playlistName: String,
      timeoutMs: Int = 8000
  ): Result<List<String>> =
      withContext(Dispatchers.IO) {
        runCatching {
          val cleanUrl = sanitizeUrl(serverUrl)
          val playlistsResult = fetchPlaylists(cleanUrl, token, timeoutMs)
          val playlists = playlistsResult.getOrThrow()
          val matchedPlaylist =
              playlists.firstOrNull { it.title.equals(playlistName, ignoreCase = true) }
                  ?: playlists.firstOrNull()
                  ?: throw IllegalArgumentException("Playlist '$playlistName' not found")

          val itemsPath = if (matchedPlaylist.key.endsWith("/items")) matchedPlaylist.key else "${matchedPlaylist.key}/items"
          val itemsUrl = "$cleanUrl$itemsPath?X-Plex-Token=$token"
          log.debug { "Fetching tracks for playlist '${matchedPlaylist.title}' from $itemsUrl" }

          val connection = (URL(itemsUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            requestMethod = "GET"
            setRequestProperty("Accept", "application/xml")
          }

          if (connection.responseCode in 200..299) {
            val trackPartKeys = parseTrackPartsXml(connection.inputStream)
            connection.disconnect()
            if (trackPartKeys.isEmpty()) {
              throw IllegalStateException("Playlist is empty")
            }
            trackPartKeys.map { partKey -> "$cleanUrl$partKey?X-Plex-Token=$token" }
          } else {
            val code = connection.responseCode
            connection.disconnect()
            throw IllegalStateException("Failed to fetch tracks: HTTP $code")
          }
        }
      }

  suspend fun fetchPlaylistTrackUrlsWithFallback(
      config: PlexServerConfig,
      playlistName: String
  ): Result<Pair<String, List<String>>> =
      withContext(Dispatchers.IO) {
        val candidateUrls = mutableListOf<String>()

        if (config.serverUrl.isNotBlank()) {
          candidateUrls.add(config.serverUrl)
        }
        candidateUrls.addAll(config.candidateUrls)

        val expandedCandidates = mutableListOf<String>()
        for (conn in candidateUrls) {
          expandedCandidates.add(conn)
          val match = Regex("""https?://(\d+-\d+-\d+-\d+)\.[a-f0-9]+\.plex\.direct:(\d+)""").find(conn)
          if (match != null) {
            val ip = match.groupValues[1].replace("-", ".")
            val port = match.groupValues[2]
            expandedCandidates.add("http://$ip:$port")
            expandedCandidates.add("https://$ip:$port")
          }
        }

        val uniqueCandidates = expandedCandidates.map { sanitizeUrl(it) }.distinct()
        log.debug { "Testing Plex candidate URLs for '$playlistName': $uniqueCandidates" }

        var lastError: Exception? = null
        for (url in uniqueCandidates) {
          log.debug { "Attempting Plex connection candidate: $url" }
          val tracksResult = fetchPlaylistTrackUrls(url, config.plexToken, playlistName, timeoutMs = 3000)
          if (tracksResult.isSuccess) {
            val trackUrls = tracksResult.getOrThrow()
            log.debug { "Successfully fetched tracks using candidate URL: $url (${trackUrls.size} tracks)" }
            return@withContext Result.success(Pair(url, trackUrls))
          } else {
            val err = tracksResult.exceptionOrNull() as? Exception
            log.debug { "Candidate URL $url failed: ${err?.message}" }
            lastError = err
          }
        }

        if (config.plexToken.isNotBlank()) {
          log.debug { "All cached candidate URLs failed. Attempting fresh server discovery via plex.tv..." }
          val plexTvResult = fetchPlexTvServers(config.plexToken)
          val discoveredServers = plexTvResult.getOrNull()
          if (!discoveredServers.isNullOrEmpty()) {
            val matchedServer = if (config.serverName.isNotBlank()) {
              discoveredServers.firstOrNull { it.name.equals(config.serverName, ignoreCase = true) }
                  ?: discoveredServers.first()
            } else {
              discoveredServers.first()
            }

            val freshConnections = matchedServer.connections.ifEmpty { listOf(matchedServer.publicAddress) }
            val tokenToUse = matchedServer.accessToken.ifEmpty { config.plexToken }

            val freshExpanded = mutableListOf<String>()
            for (conn in freshConnections) {
              freshExpanded.add(conn)
              val match = Regex("""https?://(\d+-\d+-\d+-\d+)\.[a-f0-9]+\.plex\.direct:(\d+)""").find(conn)
              if (match != null) {
                val ip = match.groupValues[1].replace("-", ".")
                val port = match.groupValues[2]
                freshExpanded.add("http://$ip:$port")
                freshExpanded.add("https://$ip:$port")
              }
            }

            for (url in freshExpanded.map { sanitizeUrl(it) }.distinct()) {
              if (uniqueCandidates.contains(url)) continue
              log.debug { "Attempting fresh plex.tv candidate URL: $url" }
              val tracksResult = fetchPlaylistTrackUrls(url, tokenToUse, playlistName, timeoutMs = 3000)
              if (tracksResult.isSuccess) {
                val trackUrls = tracksResult.getOrThrow()
                log.debug { "Successfully fetched tracks using fresh plex.tv candidate URL: $url (${trackUrls.size} tracks)" }
                return@withContext Result.success(Pair(url, trackUrls))
              } else {
                lastError = tracksResult.exceptionOrNull() as? Exception
              }
            }
          }
        }

        Result.failure(lastError ?: IllegalStateException("Could not connect to any Plex server URL"))
      }

  suspend fun createPlexTvPin(clientIdentifier: String): Result<PlexPinResponse> =
      withContext(Dispatchers.IO) {
        runCatching {
          val url = "https://plex.tv/api/v2/pins?strong=true"
          log.debug { "Creating plex.tv PIN" }
          val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "POST"
            setRequestProperty("Accept", "application/xml")
            setRequestProperty("X-Plex-Product", "AlarmClock")
            setRequestProperty("X-Plex-Client-Identifier", clientIdentifier)
          }

          if (connection.responseCode in 200..299) {
            val pin = parsePlexPinXml(connection.inputStream)
            connection.disconnect()
            pin ?: throw IllegalStateException("Invalid PIN response")
          } else {
            val resCode = connection.responseCode
            connection.disconnect()
            throw IllegalStateException("plex.tv PIN creation failed: HTTP $resCode")
          }
        }
      }

  suspend fun checkPlexTvPin(pinId: Long, clientIdentifier: String): Result<PlexPinResponse> =
      withContext(Dispatchers.IO) {
        runCatching {
          val url = "https://plex.tv/api/v2/pins/$pinId"
          val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/xml")
            setRequestProperty("X-Plex-Product", "AlarmClock")
            setRequestProperty("X-Plex-Client-Identifier", clientIdentifier)
          }

          if (connection.responseCode in 200..299) {
            val pin = parsePlexPinXml(connection.inputStream)
            connection.disconnect()
            pin ?: throw IllegalStateException("Invalid PIN response")
          } else {
            val resCode = connection.responseCode
            connection.disconnect()
            throw IllegalStateException("plex.tv PIN check failed: HTTP $resCode")
          }
        }
      }

  suspend fun fetchPlexTvServers(token: String, clientIdentifier: String = "AlarmClockClient"): Result<List<PlexServerResource>> =
      withContext(Dispatchers.IO) {
        runCatching {
          val url = "https://plex.tv/api/v2/resources?includeHttps=1"
          log.debug { "Fetching servers from plex.tv" }
          val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("X-Plex-Token", token)
            setRequestProperty("X-Plex-Product", "AlarmClock")
            setRequestProperty("X-Plex-Client-Identifier", clientIdentifier)
          }

          if (connection.responseCode in 200..299) {
            val responseText = connection.inputStream.bufferedReader().use { it.readText() }
            connection.disconnect()
            val jsonServers = parsePlexTvResourcesJson(responseText)
            if (jsonServers.isNotEmpty()) {
              jsonServers
            } else {
              parsePlexTvResourcesXml(responseText.byteInputStream())
            }
          } else {
            val code = connection.responseCode
            connection.disconnect()
            throw IllegalStateException("plex.tv returned HTTP $code")
          }
        }
      }

  private fun sanitizeUrl(rawUrl: String): String {
    var url = rawUrl.trim()
    if (!url.startsWith("http://") && !url.startsWith("https://")) {
      url = "http://$url"
    }
    return url.removeSuffix("/")
  }

  fun toHttpDirectUrl(rawUrl: String): String {
    var url = rawUrl.trim()
    val match = Regex("""https?://(\d+-\d+-\d+-\d+)\.[a-f0-9]+\.plex\.direct:(\d+)""").find(url)
    if (match != null) {
      val ip = match.groupValues[1].replace("-", ".")
      val port = match.groupValues[2]
      return "http://$ip:$port"
    }
    if (url.startsWith("https://")) {
      url = "http://" + url.removePrefix("https://")
    }
    return url.removeSuffix("/")
  }

  private fun parsePlexPinXml(inputStream: InputStream): PlexPinResponse? {
    var id: Long? = null
    var code: String? = null
    var authToken: String? = null
    try {
      val parser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        setInput(inputStream, null)
      }
      var eventType = parser.eventType
      while (eventType != XmlPullParser.END_DOCUMENT) {
        if (eventType == XmlPullParser.START_TAG && parser.name == "pin") {
          id = parser.getAttributeValue(null, "id")?.toLongOrNull()
          code = parser.getAttributeValue(null, "code")
          authToken = parser.getAttributeValue(null, "authToken")?.ifEmpty { null }
          break
        }
        eventType = parser.next()
      }
    } catch (e: Exception) {
      log.e("Error parsing Plex PIN XML: $e")
    } finally {
      runCatching { inputStream.close() }
    }
    return if (id != null && code != null) PlexPinResponse(id = id, code = code, authToken = authToken) else null
  }

  private fun parseServerFriendlyName(inputStream: InputStream): String? {
    var friendlyName: String? = null
    try {
      val parser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        setInput(inputStream, null)
      }
      var eventType = parser.eventType
      while (eventType != XmlPullParser.END_DOCUMENT) {
        if (eventType == XmlPullParser.START_TAG && parser.name == "MediaContainer") {
          friendlyName = parser.getAttributeValue(null, "friendlyName")
          break
        }
        eventType = parser.next()
      }
    } catch (e: Exception) {
      log.e("Error parsing server friendly name: $e")
    } finally {
      runCatching { inputStream.close() }
    }
    return friendlyName
  }

  private fun parsePlaylistsXml(inputStream: InputStream): List<PlexPlaylist> {
    val list = mutableListOf<PlexPlaylist>()
    try {
      val parser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        setInput(inputStream, null)
      }
      var eventType = parser.eventType
      while (eventType != XmlPullParser.END_DOCUMENT) {
        if (eventType == XmlPullParser.START_TAG && parser.name == "Playlist") {
          val title = parser.getAttributeValue(null, "title") ?: ""
          val key = parser.getAttributeValue(null, "key") ?: ""
          val composite = parser.getAttributeValue(null, "composite") ?: ""
          val duration = parser.getAttributeValue(null, "duration")?.toLongOrNull() ?: 0L
          if (title.isNotEmpty() && key.isNotEmpty()) {
            list.add(PlexPlaylist(title = title, key = key, compositeKey = composite, durationInMillis = duration))
          }
        }
        eventType = parser.next()
      }
    } catch (e: Exception) {
      log.e("Error parsing playlists XML: $e")
    } finally {
      runCatching { inputStream.close() }
    }
    return list
  }

  private fun parseTrackPartsXml(inputStream: InputStream): List<String> {
    val partKeys = mutableListOf<String>()
    try {
      val parser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        setInput(inputStream, null)
      }
      var eventType = parser.eventType
      while (eventType != XmlPullParser.END_DOCUMENT) {
        if (eventType == XmlPullParser.START_TAG && parser.name == "Part") {
          val key = parser.getAttributeValue(null, "key")
          if (!key.isNullOrEmpty()) {
            partKeys.add(key)
          }
        }
        eventType = parser.next()
      }
    } catch (e: Exception) {
      log.e("Error parsing track parts XML: $e")
    } finally {
      runCatching { inputStream.close() }
    }
    return partKeys
  }

  private fun parsePlexTvResourcesJson(jsonString: String): List<PlexServerResource> {
    val servers = mutableListOf<PlexServerResource>()
    try {
      val jsonArray = org.json.JSONArray(jsonString)
      for (i in 0 until jsonArray.length()) {
        val item = jsonArray.optJSONObject(i) ?: continue
        val provides = item.optString("provides", "")
        if (provides.contains("server", ignoreCase = true)) {
          val name = item.optString("name", "Plex Server")
          val accessToken = item.optString("accessToken", "")
          val connectionsArray = item.optJSONArray("connections")
          val connections = mutableListOf<String>()
          if (connectionsArray != null) {
            for (j in 0 until connectionsArray.length()) {
              val conn = connectionsArray.optJSONObject(j) ?: continue
              val uri = conn.optString("uri", "")
              if (uri.isNotEmpty()) {
                connections.add(uri)
              }
            }
          }
          if (connections.isNotEmpty()) {
            servers.add(
                PlexServerResource(
                    name = name,
                    accessToken = accessToken,
                    connections = connections,
                    publicAddress = connections.firstOrNull() ?: ""
                )
            )
          }
        }
      }
    } catch (e: Exception) {
      log.e("Error parsing plex.tv resources JSON: $e")
    }
    return servers
  }

  private fun parsePlexTvResourcesXml(inputStream: InputStream): List<PlexServerResource> {
    val servers = mutableListOf<PlexServerResource>()
    try {
      val parser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        setInput(inputStream, null)
      }
      var eventType = parser.eventType
      var currentServerName: String? = null
      var currentAccessToken: String? = null
      var currentConnections = mutableListOf<String>()

      while (eventType != XmlPullParser.END_DOCUMENT) {
        if (eventType == XmlPullParser.START_TAG) {
          val tag = parser.name
          if (tag.equals("Device", ignoreCase = true) || tag.equals("Resource", ignoreCase = true)) {
            val provides = parser.getAttributeValue(null, "provides") ?: ""
            if (provides.contains("server", ignoreCase = true)) {
              currentServerName = parser.getAttributeValue(null, "name") ?: "Plex Server"
              currentAccessToken = parser.getAttributeValue(null, "accessToken") ?: ""
              currentConnections = mutableListOf()
            } else {
              currentServerName = null
            }
          } else if (tag.equals("Connection", ignoreCase = true)) {
            if (currentServerName != null) {
              val uri = parser.getAttributeValue(null, "uri")
              if (!uri.isNullOrEmpty()) {
                currentConnections.add(uri)
              }
            }
          }
        } else if (eventType == XmlPullParser.END_TAG) {
          val tag = parser.name
          if (tag.equals("Device", ignoreCase = true) || tag.equals("Resource", ignoreCase = true)) {
            if (currentServerName != null && currentConnections.isNotEmpty()) {
              servers.add(
                  PlexServerResource(
                      name = currentServerName,
                      accessToken = currentAccessToken ?: "",
                      connections = currentConnections,
                      publicAddress = currentConnections.firstOrNull() ?: ""
                  )
              )
            }
            currentServerName = null
          }
        }
        eventType = parser.next()
      }
    } catch (e: Exception) {
      log.e("Error parsing plex.tv resources XML: $e")
    } finally {
      runCatching { inputStream.close() }
    }
    return servers
  }
}
