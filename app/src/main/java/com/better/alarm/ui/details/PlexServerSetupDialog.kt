package com.better.alarm.ui.details

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.better.alarm.data.Prefs
import com.better.alarm.plexamp.PlexApiClient
import com.better.alarm.plexamp.PlexConnectionMode
import com.better.alarm.plexamp.PlexPlaylist
import com.better.alarm.plexamp.PlexServerResource
import com.better.alarm.services.PlayerWrapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object PlexServerSetupDialog {

  fun show(
      context: Context,
      prefs: Prefs,
      plexApiClient: PlexApiClient,
      coroutineScope: CoroutineScope,
      onPlaylistSelected: (String) -> Unit,
  ) {
    val currentConfig = prefs.plexServerConfig()
    val clientIdentifier = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "AlarmClockClient"
    var testPlayer: PlayerWrapper? = null

    val layout = LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL
      val padding = (16 * resources.displayMetrics.density).toInt()
      setPadding(padding, padding / 2, padding, padding / 2)
    }

    val modeTitle = TextView(context).apply {
      text = "Connection Method"
      textSize = 14f
    }
    layout.addView(modeTitle)

    val modeGroup = RadioGroup(context).apply {
      orientation = RadioGroup.HORIZONTAL
    }
    val directRadio = RadioButton(context).apply {
      text = "Direct Server URL"
      id = View.generateViewId()
    }
    val plexTvRadio = RadioButton(context).apply {
      text = "plex.tv Account"
      id = View.generateViewId()
    }
    modeGroup.addView(directRadio)
    modeGroup.addView(plexTvRadio)
    layout.addView(modeGroup)

    val serverUrlInput = EditText(context).apply {
      hint = "Server URL (e.g. http://192.168.1.100:32400)"
      setText(currentConfig.serverUrl.ifEmpty { "http://192.168.1.100:32400" })
    }
    layout.addView(serverUrlInput)

    val tokenInput = EditText(context).apply {
      hint = "X-Plex-Token"
      inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
      setText(currentConfig.plexToken)
    }
    layout.addView(tokenInput)

    val helpTokenBtn = Button(context).apply {
      text = "How to find your X-Plex-Token"
      textSize = 12f
      setOnClickListener {
        showTokenHelpDialog(context)
      }
    }
    layout.addView(helpTokenBtn)

    val plexTvSignInBtn = Button(context).apply {
      text = "Sign In with plex.tv"
      visibility = View.GONE
    }
    layout.addView(plexTvSignInBtn)

    val serverLabel = TextView(context).apply {
      text = "Select Discovered Server:"
      visibility = View.GONE
      val topPadding = (8 * resources.displayMetrics.density).toInt()
      setPadding(0, topPadding, 0, 0)
    }
    layout.addView(serverLabel)

    val serverSpinner = Spinner(context).apply {
      visibility = View.GONE
    }
    layout.addView(serverSpinner)

    val playlistLabel = TextView(context).apply {
      text = "Select Audio Playlist:"
      visibility = View.GONE
      val topPadding = (8 * resources.displayMetrics.density).toInt()
      setPadding(0, topPadding, 0, 0)
    }
    layout.addView(playlistLabel)

    val playlistSpinner = Spinner(context).apply {
      visibility = View.GONE
    }
    layout.addView(playlistSpinner)

    val previewBtn = Button(context).apply {
      text = "Preview Audio Stream"
      visibility = View.GONE
    }
    layout.addView(previewBtn)

    val statusText = TextView(context).apply {
      text = ""
      setTextColor(Color.GRAY)
      val topPadding = (8 * resources.displayMetrics.density).toInt()
      setPadding(0, topPadding, 0, topPadding)
    }
    layout.addView(statusText)

    var discoveredServers = listOf<PlexServerResource>()
    var fetchedPlaylists = listOf<PlexPlaylist>()

    val cachedTitlesString = prefs.plexCachedPlaylists.value
    val lastPlaylistName = prefs.plexLastPlaylist.value

    if (cachedTitlesString.isNotBlank()) {
      val cachedTitles = cachedTitlesString.split(",").map { it.trim() }.filter { it.isNotEmpty() }
      if (cachedTitles.isNotEmpty()) {
        fetchedPlaylists = cachedTitles.map { PlexPlaylist(title = it, key = "") }
        val adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_item,
            cachedTitles
        ).apply {
          setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        playlistSpinner.adapter = adapter
        val selectedIdx = cachedTitles.indexOfFirst { it.equals(lastPlaylistName, ignoreCase = true) }.coerceAtLeast(0)
        playlistSpinner.setSelection(selectedIdx)
        playlistLabel.visibility = View.VISIBLE
        playlistSpinner.visibility = View.VISIBLE
        previewBtn.visibility = View.VISIBLE
        statusText.text = "Loaded ${cachedTitles.size} cached playlists."
        statusText.setTextColor(Color.GRAY)
      }
    }

    fun updateFieldsForMode(isDirect: Boolean) {
      if (isDirect) {
        serverUrlInput.visibility = View.VISIBLE
        serverUrlInput.hint = "Server URL (e.g. http://192.168.1.100:32400)"
        tokenInput.visibility = View.VISIBLE
        tokenInput.hint = "X-Plex-Token"
        helpTokenBtn.visibility = View.VISIBLE
        plexTvSignInBtn.visibility = View.GONE
        serverLabel.visibility = View.GONE
        serverSpinner.visibility = View.GONE
      } else {
        serverUrlInput.visibility = View.GONE
        tokenInput.visibility = View.VISIBLE
        tokenInput.hint = "plex.tv Auth Token (auto-filled on sign-in)"
        helpTokenBtn.visibility = View.VISIBLE
        plexTvSignInBtn.visibility = View.VISIBLE
      }
    }

    if (currentConfig.mode == PlexConnectionMode.PLEX_TV) {
      plexTvRadio.isChecked = true
      updateFieldsForMode(false)
    } else {
      directRadio.isChecked = true
      updateFieldsForMode(true)
    }

    modeGroup.setOnCheckedChangeListener { _, checkedId ->
      updateFieldsForMode(checkedId == directRadio.id)
    }

    previewBtn.setOnClickListener {
      if (testPlayer != null) {
        testPlayer?.stop()
        testPlayer = null
        previewBtn.text = "Preview Audio Stream"
        statusText.text = "Stopped audio preview."
        statusText.setTextColor(Color.GRAY)
      } else {
        val selectedPlaylist = if (playlistSpinner.visibility == View.VISIBLE && fetchedPlaylists.isNotEmpty()) {
          fetchedPlaylists[playlistSpinner.selectedItemPosition].title
        } else {
          ""
        }

        if (selectedPlaylist.isEmpty()) return@setOnClickListener

        statusText.text = "Fetching audio stream for '$selectedPlaylist'..."
        statusText.setTextColor(Color.GRAY)

        coroutineScope.launch {
          val config = prefs.plexServerConfig()
          val trackResult = plexApiClient.fetchPlaylistTrackUrlsWithFallback(config, selectedPlaylist)
          withContext(Dispatchers.Main) {
            val (workingUrl, trackUrls) = trackResult.getOrNull() ?: Pair(null, null)
            if (!workingUrl.isNullOrEmpty() && !trackUrls.isNullOrEmpty()) {
              prefs.plexServerUrl.value = workingUrl
              val streamUrl = trackUrls.random()
              statusText.text = "Streaming '$selectedPlaylist' inside app..."
              statusText.setTextColor(Color.GREEN)
              previewBtn.text = "Stop Audio Preview"

              testPlayer = PlayerWrapper(context.resources, context, com.better.alarm.logger.Logger.create()).apply {
                setPerceivedVolume(1.0f)
                setDataSource(streamUrl)
                startAlarm()
              }
            } else {
              statusText.text = "Could not fetch audio stream for '$selectedPlaylist'"
              statusText.setTextColor(Color.RED)
            }
          }
        }
      }
    }

    fun loadPlaylistsForServer(connections: List<String>, targetToken: String, serverName: String) {
      statusText.text = "Loading playlists from '$serverName'..."
      statusText.setTextColor(Color.GRAY)

      coroutineScope.launch {
        val result = plexApiClient.fetchWorkingServerAndPlaylists(connections, targetToken)
        withContext(Dispatchers.Main) {
          result.fold(
              onSuccess = { (workingUrl, playlists) ->
                fetchedPlaylists = playlists
                prefs.plexServerUrl.value = workingUrl
                prefs.plexToken.value = targetToken
                prefs.plexServerName.value = serverName
                prefs.plexServerCandidateUrls.value = connections.joinToString(",")

                if (playlists.isNotEmpty()) {
                  val playlistTitles = playlists.map { it.title }
                  prefs.plexCachedPlaylists.value = playlistTitles.joinToString(",")
                  statusText.text = "Connected to '$serverName'! ${playlists.size} playlists found."
                  statusText.setTextColor(Color.GREEN)

                  val adapter = ArrayAdapter(
                      context,
                      android.R.layout.simple_spinner_item,
                      playlistTitles
                  ).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                  }
                  playlistSpinner.adapter = adapter
                  val selectedIdx = playlistTitles.indexOfFirst { it.equals(prefs.plexLastPlaylist.value, ignoreCase = true) }.coerceAtLeast(0)
                  playlistSpinner.setSelection(selectedIdx)
                  playlistLabel.visibility = View.VISIBLE
                  playlistSpinner.visibility = View.VISIBLE
                  previewBtn.visibility = View.VISIBLE
                } else {
                  statusText.text = "Connected to '$serverName', but no audio playlists were found."
                  statusText.setTextColor(Color.YELLOW)
                  playlistLabel.visibility = View.GONE
                  playlistSpinner.visibility = View.GONE
                  previewBtn.visibility = View.GONE
                }
              },
              onFailure = { error ->
                statusText.text = "Failed to load playlists: ${error.message}"
                statusText.setTextColor(Color.RED)
              }
          )
        }
      }
    }

    plexTvSignInBtn.setOnClickListener {
      statusText.text = "Creating plex.tv sign-in PIN..."
      statusText.setTextColor(Color.GRAY)

      coroutineScope.launch {
        val pinResult = plexApiClient.createPlexTvPin(clientIdentifier)
        withContext(Dispatchers.Main) {
          pinResult.fold(
              onSuccess = { pinResponse ->
                val authUrl = "https://app.plex.tv/auth#?clientID=$clientIdentifier&code=${pinResponse.code}&context%5Bdevice%5D%5Bproduct%5D=AlarmClock"
                try {
                  context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)))
                  statusText.text = "Opened browser for plex.tv sign-in. Waiting for approval..."
                  statusText.setTextColor(Color.BLUE)
                } catch (e: Exception) {
                  statusText.text = "Could not open browser. PIN: ${pinResponse.code}"
                }

                coroutineScope.launch {
                  var attempts = 0
                  var acquiredToken: String? = null
                  while (attempts < 60 && acquiredToken == null) {
                    delay(3000)
                    attempts++
                    val checkResult = plexApiClient.checkPlexTvPin(pinResponse.id, clientIdentifier)
                    val checkPin = checkResult.getOrNull()
                    if (checkPin?.authToken != null) {
                      acquiredToken = checkPin.authToken
                    }
                  }

                  withContext(Dispatchers.Main) {
                    if (acquiredToken != null) {
                      tokenInput.setText(acquiredToken)
                      statusText.text = "Signed in with plex.tv! Discovering servers..."
                      statusText.setTextColor(Color.GREEN)

                      coroutineScope.launch {
                        val serversResult = plexApiClient.fetchPlexTvServers(acquiredToken)
                        withContext(Dispatchers.Main) {
                          serversResult.fold(
                              onSuccess = { servers ->
                                discoveredServers = servers
                                if (servers.isNotEmpty()) {
                                  val serverNames = servers.map { it.name }
                                  val serverAdapter = ArrayAdapter(
                                      context,
                                      android.R.layout.simple_spinner_item,
                                      serverNames
                                  ).apply {
                                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                                  }
                                  serverSpinner.adapter = serverAdapter
                                  serverLabel.visibility = View.VISIBLE
                                  serverSpinner.visibility = View.VISIBLE

                                  val firstServer = servers.first()
                                  val targetToken = firstServer.accessToken.ifEmpty { acquiredToken }
                                  val connList = if (firstServer.connections.isNotEmpty()) firstServer.connections else listOf(firstServer.publicAddress)

                                  loadPlaylistsForServer(connList, targetToken, firstServer.name)
                                }
                              },
                              onFailure = { err ->
                                statusText.text = "Server discovery failed: ${err.message}"
                              }
                          )
                        }
                      }
                    } else {
                      statusText.text = "plex.tv sign-in timed out. Please try again."
                      statusText.setTextColor(Color.RED)
                    }
                  }
                }
              },
              onFailure = { err ->
                statusText.text = "Failed to create plex.tv PIN: ${err.message}"
                statusText.setTextColor(Color.RED)
              }
          )
        }
      }
    }

    val dialog = AlertDialog.Builder(context)
        .setTitle("Plex Server Setup")
        .setView(layout)
        .setNeutralButton("Test Connection & Fetch Playlists", null)
        .setPositiveButton(android.R.string.ok, null)
        .setNegativeButton(android.R.string.cancel, null)
        .create()

    dialog.setOnDismissListener {
      testPlayer?.stop()
      testPlayer = null
    }

    dialog.show()

    val testButton: Button? = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
    val okButton: Button? = dialog.getButton(AlertDialog.BUTTON_POSITIVE)

    testButton?.setOnClickListener {
      val isDirect = directRadio.isChecked
      val token = tokenInput.text.toString().trim()

      if (token.isEmpty()) {
        statusText.text = "Please enter Token or tap Sign In"
        statusText.setTextColor(Color.RED)
        return@setOnClickListener
      }

      if (isDirect) {
        val url = serverUrlInput.text.toString().trim()
        if (url.isEmpty()) {
          statusText.text = "Please enter Server URL"
          statusText.setTextColor(Color.RED)
          return@setOnClickListener
        }

        statusText.text = "Testing direct connection..."
        statusText.setTextColor(Color.GRAY)

        loadPlaylistsForServer(listOf(url), token, "Direct Server")
      } else {
        statusText.text = "Discovering servers from plex.tv..."
        statusText.setTextColor(Color.GRAY)

        coroutineScope.launch {
          val serversResult = plexApiClient.fetchPlexTvServers(token)
          withContext(Dispatchers.Main) {
            serversResult.fold(
                onSuccess = { servers ->
                  discoveredServers = servers
                  if (servers.isNotEmpty()) {
                    val serverNames = servers.map { it.name }
                    val serverAdapter = ArrayAdapter(
                        context,
                        android.R.layout.simple_spinner_item,
                        serverNames
                    ).apply {
                      setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                    }
                    serverSpinner.adapter = serverAdapter
                    serverLabel.visibility = View.VISIBLE
                    serverSpinner.visibility = View.VISIBLE

                    serverSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                      override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                        val selectedServer = discoveredServers[position]
                        val targetToken = selectedServer.accessToken.ifEmpty { token }
                        val connList = if (selectedServer.connections.isNotEmpty()) selectedServer.connections else listOf(selectedServer.publicAddress)
                        loadPlaylistsForServer(connList, targetToken, selectedServer.name)
                      }

                      override fun onNothingSelected(parent: AdapterView<*>?) {}
                    }

                    val firstServer = servers.first()
                    val targetToken = firstServer.accessToken.ifEmpty { token }
                    val connList = if (firstServer.connections.isNotEmpty()) firstServer.connections else listOf(firstServer.publicAddress)
                    loadPlaylistsForServer(connList, targetToken, firstServer.name)
                  } else {
                    statusText.text = "No Plex servers found on this account."
                    statusText.setTextColor(Color.RED)
                    serverLabel.visibility = View.GONE
                    serverSpinner.visibility = View.GONE
                  }
                },
                onFailure = { error ->
                  statusText.text = "plex.tv auth failed: ${error.message}"
                  statusText.setTextColor(Color.RED)
                }
            )
          }
        }
      }
    }

    okButton?.setOnClickListener {
      val selectedPlaylist = if (playlistSpinner.visibility == View.VISIBLE && fetchedPlaylists.isNotEmpty()) {
        fetchedPlaylists[playlistSpinner.selectedItemPosition].title
      } else {
        ""
      }

      if (selectedPlaylist.isNotEmpty()) {
        prefs.plexLastPlaylist.value = selectedPlaylist
        onPlaylistSelected(selectedPlaylist)
        dialog.dismiss()
      } else {
        Toast.makeText(context, "Please test connection and select a playlist", Toast.LENGTH_SHORT).show()
      }
    }
  }

  private fun showTokenHelpDialog(context: Context) {
    val message = """
      How to find your X-Plex-Token:
      
      1. Open the Plex Web App in a browser (https://app.plex.tv) and sign in.
      2. Click on any track or album in your library.
      3. Click the '...' (More Options) menu button and select 'View XML'.
      4. Look at the browser's address bar at the top for:
         X-Plex-Token=XXXXXXXXXXXXXXX
      5. Copy the 20-character token and paste it into the token field!
    """.trimIndent()

    AlertDialog.Builder(context)
        .setTitle("Finding Your X-Plex-Token")
        .setMessage(message)
        .setPositiveButton("Open app.plex.tv") { _, _ ->
          try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://app.plex.tv")))
          } catch (e: Exception) {
            // Ignore if no browser
          }
        }
        .setNegativeButton(android.R.string.ok, null)
        .show()
  }
}
