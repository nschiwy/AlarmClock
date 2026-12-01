package com.better.alarm.services

import com.better.alarm.R
import com.better.alarm.data.Alarmtone
import com.better.alarm.logger.Logger
import com.better.alarm.plexamp.PlexampController
import io.reactivex.Observable
import io.reactivex.disposables.Disposable
import io.reactivex.disposables.Disposables

class PlexampPlugin(
    private val log: Logger,
    private val plexampController: PlexampController,
    private val fallbackPlayerFactory: () -> Player,
) : AlertPlugin {
  private var fallbackPlayer: Player? = null

  override fun go(
      alarm: PluginAlarmData,
      prealarm: Boolean,
      targetVolume: Observable<TargetVolume>
  ): Disposable {
    val tone = alarm.alarmtone
    if (tone !is Alarmtone.Plexamp) {
      return Disposables.empty()
    }

    log.debug { "[PlexampPlugin] go with playlist '${tone.playlist}' (prealarm: $prealarm)" }
    var started = false
    try {
      started = plexampController.playPlaylist(tone.playlist, tone.playlistUri)
    } catch (e: Exception) {
      log.error { "[PlexampPlugin] Failed to launch Plexamp: $e" }
    }

    if (!started) {
      log.warning { "[PlexampPlugin] Plexamp could not be started, activating fallback player" }
      fallbackPlayer =
          fallbackPlayerFactory().apply {
            try {
              reset()
              setDataSourceFromResource(R.raw.fallbackring)
              setPerceivedVolume(1.0f)
              startAlarm()
            } catch (e: Exception) {
              log.error { "[PlexampPlugin] Fallback player failed: $e" }
            }
          }
    }

    return Disposables.fromAction {
      log.debug { "[PlexampPlugin] Stopping Plexamp / audio" }
      plexampController.stopPlayback()
      try {
        fallbackPlayer?.stop()
      } finally {
        fallbackPlayer = null
      }
    }
  }
}
