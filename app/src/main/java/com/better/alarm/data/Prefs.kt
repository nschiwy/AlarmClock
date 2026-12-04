package com.better.alarm.data

import com.better.alarm.data.stores.PrimitiveDataStoreFactory
import com.better.alarm.data.stores.RxDataStore
import com.better.alarm.data.stores.intStringDataStore
import io.reactivex.Observable
import io.reactivex.Single

/** Created by Yuriy on 10.06.2017. */
enum class Layout {
  CLASSIC,
  COMPACT,
  BOLD
}

class Prefs
private constructor(
    val is24HourFormat: Single<Boolean>,
    val preAlarmDuration: RxDataStore<Int>,
    val preAlarmVolume: RxDataStore<Int>,
    val snoozeDuration: RxDataStore<Int>,
    val listRowLayout: RxDataStore<String>,
    val autoSilence: RxDataStore<Int>,
    val fadeInTimeInSeconds: RxDataStore<Int>,
    val vibrate: RxDataStore<Boolean>,
    val skipDuration: RxDataStore<Int>,
    val longClickDismiss: RxDataStore<Boolean>,
    val theme: RxDataStore<String>,
    val defaultRingtone: RxDataStore<String>,
    val plexServerUrl: RxDataStore<String>,
    val plexToken: RxDataStore<String>,
    val plexServerName: RxDataStore<String>,
    val plexServerCandidateUrls: RxDataStore<String>,
    val plexLastPlaylist: RxDataStore<String>,
    val plexCachedPlaylists: RxDataStore<String>,
) {
  fun layout(): Layout {
    return listRowLayout().take(1).blockingFirst()
  }

  fun listRowLayout(): Observable<Layout> {
    return listRowLayout.observe().map {
      when (it) {
        LIST_ROW_LAYOUT_CLASSIC -> Layout.CLASSIC
        LIST_ROW_LAYOUT_COMPACT -> Layout.COMPACT
        else -> Layout.BOLD
      }
    }
  }

  fun defaultRingtone(): Alarmtone {
    return Alarmtone.fromString(defaultRingtone.value)
  }

  fun plexServerConfig(): com.better.alarm.plexamp.PlexServerConfig {
    val candidates =
        plexServerCandidateUrls.value
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    return com.better.alarm.plexamp.PlexServerConfig(
        serverUrl = plexServerUrl.value,
        plexToken = plexToken.value,
        serverName = plexServerName.value,
        candidateUrls = candidates,
    )
  }

  companion object {

    @JvmStatic
    fun create(is24HourFormat: Single<Boolean>, factory: PrimitiveDataStoreFactory): Prefs {
      return Prefs(
          is24HourFormat = is24HourFormat,
          preAlarmDuration = factory.intStringDataStore(KEY_PREALARM_DURATION, 30),
          preAlarmVolume = factory.intDataStore(KEY_PREALARM_VOLUME, 5),
          snoozeDuration = factory.intStringDataStore(KEY_ALARM_SNOOZE, 10),
          listRowLayout = factory.stringDataStore(LIST_ROW_LAYOUT, LIST_ROW_LAYOUT_BOLD),
          autoSilence = factory.intStringDataStore(KEY_AUTO_SILENCE, 10),
          fadeInTimeInSeconds = factory.intStringDataStore(KEY_FADE_IN_TIME_SEC, 30),
          vibrate = factory.booleanDataStore(KEY_VIBRATE, true),
          skipDuration = factory.intStringDataStore(KEY_SKIP_DURATION, 30),
          longClickDismiss = factory.booleanDataStore(KEY_LONGCLICK_DISMISS, true),
          theme = factory.stringDataStore(KEY_THEME, "deusex"),
          defaultRingtone =
              factory.stringDataStore(KEY_DEFAULT_RINGTONE, Alarmtone.SystemDefault.asString()),
          plexServerUrl = factory.stringDataStore(KEY_PLEX_SERVER_URL, ""),
          plexToken = factory.stringDataStore(KEY_PLEX_TOKEN, ""),
          plexServerName = factory.stringDataStore(KEY_PLEX_SERVER_NAME, ""),
          plexServerCandidateUrls = factory.stringDataStore(KEY_PLEX_SERVER_CANDIDATE_URLS, ""),
          plexLastPlaylist = factory.stringDataStore(KEY_PLEX_LAST_PLAYLIST, ""),
          plexCachedPlaylists = factory.stringDataStore(KEY_PLEX_CACHED_PLAYLISTS, ""),
      )
    }

    const val KEY_PLEX_SERVER_URL = "plex_server_url"
    const val KEY_PLEX_TOKEN = "plex_token"
    const val KEY_PLEX_SERVER_NAME = "plex_server_name"
    const val KEY_PLEX_SERVER_CANDIDATE_URLS = "plex_server_candidate_urls"
    const val KEY_PLEX_LAST_PLAYLIST = "plex_last_playlist"
    const val KEY_PLEX_CACHED_PLAYLISTS = "plex_cached_playlists"

    const val KEY_THEME = "ui_theme"
    const val KEY_VIBRATE = "vibrate"
    const val KEY_SKIP_DURATION = "skip_notification_time"
    const val KEY_ALARM_IN_SILENT_MODE = "alarm_in_silent_mode"
    const val KEY_ALARM_SNOOZE = "snooze_duration"
    const val KEY_AUTO_SILENCE = "auto_silence"
    const val KEY_PREALARM_DURATION = "prealarm_duration"
    const val KEY_FADE_IN_TIME_SEC = "fade_in_time_sec"
    const val KEY_LONGCLICK_DISMISS = "longclick_dismiss_key"
    const val MAX_PREALARM_VOLUME = 10
    const val KEY_PREALARM_VOLUME = "key_prealarm_volume"
    const val KEY_VOLUME_PREFERENCE = "volume_preference"
    const val KEY_DEFAULT_RINGTONE = "default_ringtone"
    const val LIST_ROW_LAYOUT = "ui_list_row_layout"
    const val LIST_ROW_LAYOUT_COMPACT = "compact"
    const val LIST_ROW_LAYOUT_CLASSIC = "classic"
    const val LIST_ROW_LAYOUT_BOLD = "bold"
  }
}
