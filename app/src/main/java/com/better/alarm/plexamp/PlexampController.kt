package com.better.alarm.plexamp

import android.app.PendingIntent
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.provider.MediaStore
import android.view.KeyEvent
import com.better.alarm.logger.Logger

class PlexampController(
    private val context: Context,
    private val log: Logger,
) {
  companion object {
    const val PLEXAMP_PACKAGE = "tv.plex.labs.plexamp"
  }

  fun isPlexampInstalled(): Boolean {
    return try {
      context.packageManager.getPackageInfo(PLEXAMP_PACKAGE, 0)
      true
    } catch (e: PackageManager.NameNotFoundException) {
      false
    }
  }

  fun playPlaylist(playlist: String, playlistUri: String? = null): Boolean {
    log.debug { "Triggering Plexamp playlist '$playlist' (uri: $playlistUri)" }
    return try {
      val intent =
          when {
            !playlistUri.isNullOrEmpty() -> {
              Intent(Intent.ACTION_VIEW, Uri.parse(playlistUri)).apply {
                setPackage(PLEXAMP_PACKAGE)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
              }
            }
            playlist.startsWith("http://") ||
                playlist.startsWith("https://") ||
                playlist.startsWith("plexamp://") -> {
              Intent(Intent.ACTION_VIEW, Uri.parse(playlist)).apply {
                setPackage(PLEXAMP_PACKAGE)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
              }
            }
            else -> {
              Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                setPackage(PLEXAMP_PACKAGE)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/playlist")
                putExtra("android.intent.extra.focus", "Audio.Playlist")
                putExtra(SearchManager.QUERY, playlist)
                putExtra("query", playlist)
              }
            }
          }

      try {
        context.startActivity(intent)
      } catch (e: Exception) {
        log.debug { "Direct startActivity failed, using PendingIntent: $e" }
        val pendingIntent =
            PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val options = android.app.ActivityOptions.makeBasic()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
          if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            options.setPendingIntentBackgroundActivityLaunchAllowed(true)
          }
          pendingIntent.send(context, 0, null, null, null, null, options.toBundle())
        } else {
          pendingIntent.send()
        }
      }
      true
    } catch (e: Exception) {
      log.error { "Failed to start Plexamp: $e" }
      false
    }
  }

  fun playPlaylistInBackground(playlist: String, playlistUri: String? = null): Boolean {
    return playPlaylist(playlist, playlistUri)
  }

  fun stopPlayback() {
    log.debug { "Stopping Plexamp playback" }
    try {
      // 1. Send targeted MEDIA_BUTTON Intent for PAUSE to Plexamp
      val pauseIntent =
          Intent(Intent.ACTION_MEDIA_BUTTON).apply {
            setPackage(PLEXAMP_PACKAGE)
            putExtra(
                Intent.EXTRA_KEY_EVENT,
                KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
          }
      context.sendBroadcast(pauseIntent)

      val pauseUpIntent =
          Intent(Intent.ACTION_MEDIA_BUTTON).apply {
            setPackage(PLEXAMP_PACKAGE)
            putExtra(
                Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
          }
      context.sendBroadcast(pauseUpIntent)

      // 2. Also dispatch system media key event via AudioManager
      val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
      audioManager?.dispatchMediaKeyEvent(
          KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
      audioManager?.dispatchMediaKeyEvent(
          KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
    } catch (e: Exception) {
      log.error { "Failed to stop Plexamp playback: $e" }
    }
  }

  fun openPlexampInPlayStore() {
    try {
      val intent =
          Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PLEXAMP_PACKAGE")).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
          }
      context.startActivity(intent)
    } catch (e: Exception) {
      val webIntent =
          Intent(
                  Intent.ACTION_VIEW,
                  Uri.parse("https://play.google.com/store/apps/details?id=$PLEXAMP_PACKAGE"))
              .apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
      context.startActivity(webIntent)
    }
  }
}
