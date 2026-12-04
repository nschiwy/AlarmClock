package com.better.alarm.services

import com.better.alarm.R
import com.better.alarm.data.Alarmtone
import com.better.alarm.data.Prefs
import com.better.alarm.data.ringtoneManagerUri
import com.better.alarm.logger.Logger
import com.better.alarm.plexamp.PlexApiClient
import com.better.alarm.plexamp.PlexampController
import io.reactivex.Observable
import io.reactivex.Scheduler
import io.reactivex.disposables.CompositeDisposable
import io.reactivex.disposables.Disposable
import io.reactivex.disposables.Disposables
import io.reactivex.functions.BiFunction
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking

class PlexampPlugin(
    private val log: Logger,
    private val plexampController: PlexampController,
    private val plexApiClient: PlexApiClient,
    private val prefs: Prefs,
    private val playerFactory: () -> Player,
    private val prealarmVolume: Observable<Int>,
    private val fadeInTimeInMillis: Observable<Int>,
    private val scheduler: Scheduler,
) : AlertPlugin {
  companion object {
    private const val FAST_FADE_IN_TIME = 5000
    private const val FADE_IN_STEPS = 100
    private const val SILENT = 0f
  }

  private var player: Player? = null
  private var fallbackPlayer: Player? = null
  private var disposable = Disposables.empty()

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
    var startedInAppStream = false
    val config = prefs.plexServerConfig()

    if (config.isValid) {
      try {
        log.debug { "[PlexampPlugin] Plex PMS configured (${config.serverUrl}), candidate URLs: ${config.candidateUrls}" }
        val tracksResult = runBlocking {
          plexApiClient.fetchPlaylistTrackUrlsWithFallback(config, tone.playlist)
        }

        val (workingUrl, trackUrls) = tracksResult.getOrNull() ?: Pair(null, null)
        if (!workingUrl.isNullOrEmpty() && !trackUrls.isNullOrEmpty()) {
          prefs.plexServerUrl.value = workingUrl
          val streamUrl = trackUrls.random()
          log.debug { "[PlexampPlugin] Starting native in-app stream from $workingUrl: $streamUrl" }
          player = playerFactory().apply {
            setPerceivedVolume(0f)
            setDataSource(streamUrl)
            startAlarm()
          }
          startedInAppStream = true
        } else {
          log.warning { "[PlexampPlugin] fetchPlaylistTrackUrlsWithFallback returned no tracks for playlist '${tone.playlist}'" }
        }
      } catch (e: Exception) {
        log.error { "[PlexampPlugin] Failed native in-app Plex stream: $e" }
      }
    }

    if (startedInAppStream) {
      val volume: Observable<Float> =
          targetVolume.switchMap { vol ->
            when (vol) {
              TargetVolume.MUTED -> Observable.just(SILENT)
              TargetVolume.FADED_IN -> fadeInSlow(prealarm)
              TargetVolume.FADED_IN_FAST -> fadeIn(FAST_FADE_IN_TIME, prealarm)
            }
          }

      val volumeSub = volume.subscribe { currentVolume -> player?.setPerceivedVolume(currentVolume) }
      disposable = CompositeDisposable(volumeSub, Disposables.fromAction { player?.stopAndCleanup() })
      return disposable
    }

    // Fallback: if in-app stream wasn't configured or failed, play fallback alarm sound so user is guaranteed to hear alarm!
    log.warning { "[PlexampPlugin] Plex stream failed or unavailable, activating fallback player" }
    fallbackPlayer =
        playerFactory().apply {
          try {
            reset()
            val defaultToneUri = prefs.defaultRingtone().ringtoneManagerUri()
            if (defaultToneUri != null) {
              try {
                setDataSource(defaultToneUri)
                setPerceivedVolume(1.0f)
                startAlarm()
                return@apply
              } catch (e: Exception) {
                log.warning { "[PlexampPlugin] Default ringtone playback failed: $e, falling back to raw resource" }
                reset()
              }
            }
            setDataSourceFromResource(R.raw.fallbackring)
            setPerceivedVolume(1.0f)
            startAlarm()
          } catch (e: Exception) {
            log.error { "[PlexampPlugin] Fallback player failed: $e" }
          }
        }

    try {
      plexampController.playPlaylist(tone.playlist, tone.playlistUri)
    } catch (e: Exception) {
      log.error { "[PlexampPlugin] Failed to launch external Plexamp app: $e" }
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

  private fun fadeInSlow(prealarm: Boolean) =
      fadeInTimeInMillis.firstOrError().flatMapObservable { fadeIn(it, prealarm) }

  private fun observeVolume(prealarm: Boolean): Observable<Float> {
    val maxVolume = 11
    return if (!prealarm) Observable.just(1f)
    else
      prealarmVolume.map {
        it.plus(1)
            .coerceAtMost(maxVolume)
            .toFloat()
            .div(maxVolume)
            .div(2)
      }
  }

  private fun fadeIn(time: Int, prealarm: Boolean): Observable<Float> {
    val fadeInTime: Long = time.toLong()
    val fadeInStep: Long = fadeInTime / FADE_IN_STEPS

    val fadeIn =
        Observable.interval(fadeInStep, TimeUnit.MILLISECONDS, scheduler)
            .map { it * fadeInStep }
            .takeWhile { it <= fadeInTime }
            .map { elapsed -> elapsed.toFloat() / fadeInTime }
            .map { fraction -> fraction * fraction }

    return Observable.combineLatest(
        observeVolume(prealarm),
        fadeIn,
        BiFunction<Float, Float, Float> { targetVolume, fadePercentage ->
          fadePercentage * targetVolume
        })
  }

  private fun Player.stopAndCleanup() {
    try {
      stop()
    } finally {
      player = null
    }
  }
}
