package com.better.alarm

import com.better.alarm.data.Alarmtone
import com.better.alarm.data.Prefs
import com.better.alarm.logger.Logger
import com.better.alarm.plexamp.PlexApiClient
import com.better.alarm.plexamp.PlexServerConfig
import com.better.alarm.plexamp.PlexampController
import com.better.alarm.services.Player
import com.better.alarm.services.PlexampPlugin
import com.better.alarm.services.PluginAlarmData
import com.better.alarm.services.TargetVolume
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.reactivex.Observable
import io.reactivex.schedulers.Schedulers
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class PlexampPluginTest {
  private val controllerMock = mockk<PlexampController>(relaxed = true)
  private val clientMock = mockk<PlexApiClient>(relaxed = true)
  private val prefsMock = mockk<Prefs>(relaxed = true)
  private val playerMock = mockk<Player>(relaxed = true)

  init {
    every { prefsMock.plexServerConfig() } returns PlexServerConfig()
  }

  private val plugin =
      PlexampPlugin(
          log = Logger.create(),
          plexampController = controllerMock,
          plexApiClient = clientMock,
          prefs = prefsMock,
          playerFactory = { playerMock },
          prealarmVolume = Observable.just(5),
          fadeInTimeInMillis = Observable.just(1000),
          scheduler = Schedulers.trampoline(),
      )

  @Test
  fun `non-plexamp alarmtone does not trigger plexamp or player`() {
    val disposable =
        plugin.go(
            PluginAlarmData(1, Alarmtone.Default, "Alarm"),
            false,
            Observable.just(TargetVolume.FADED_IN),
        )

    verify(exactly = 0) { controllerMock.playPlaylist(any(), any()) }
    verify(exactly = 0) { playerMock.startAlarm() }

    disposable.dispose()
    verify(exactly = 0) { controllerMock.stopPlayback() }
  }

  @Test
  fun `plexamp alarmtone triggers fallback player with app default ringtone when no direct server configured`() {
    every { controllerMock.playPlaylist("Morning Chill", null) } returns true
    every { prefsMock.defaultRingtone() } returns Alarmtone.Default

    val disposable =
        plugin.go(
            PluginAlarmData(1, Alarmtone.Plexamp("Morning Chill"), "Alarm"),
            false,
            Observable.just(TargetVolume.FADED_IN),
        )

    verify { controllerMock.playPlaylist("Morning Chill", null) }
    verify { playerMock.setDataSource(Alarmtone.defaultAlarmAlertUri) }
    verify { playerMock.startAlarm() }

    disposable.dispose()
    verify { controllerMock.stopPlayback() }
  }

  @Test
  fun `plexamp failure uses raw fallback ringtone if default ringtone fails`() {
    every { controllerMock.isPlexampInstalled() } returns false
    every { controllerMock.playPlaylist("Broken Playlist", null) } returns false
    every { prefsMock.defaultRingtone() } returns Alarmtone.Default
    every { playerMock.setDataSource(any()) } throws RuntimeException("Default ringtone unplayable")

    val disposable =
        plugin.go(
            PluginAlarmData(1, Alarmtone.Plexamp("Broken Playlist"), "Alarm"),
            false,
            Observable.just(TargetVolume.FADED_IN),
        )

    verify { controllerMock.playPlaylist("Broken Playlist", null) }
    verify { playerMock.setDataSourceFromResource(R.raw.fallbackring) }
    verify { playerMock.startAlarm() }

    disposable.dispose()
    verify { controllerMock.stopPlayback() }
    verify { playerMock.stop() }
  }

  @Test
  fun `alarmtone serialization and deserialization for Plexamp`() {
    val tone = Alarmtone.Plexamp("Chill Beats")
    assertThat(tone.asString()).isEqualTo("Plexamp:Chill Beats")
    assertThat(Alarmtone.fromString("Plexamp:Chill Beats")).isEqualTo(tone)

    val toneWithUri = Alarmtone.Plexamp("Chill Beats", "https://listen.plex.tv/test")
    assertThat(toneWithUri.asString()).isEqualTo("Plexamp:Chill Beats|https://listen.plex.tv/test")
    assertThat(Alarmtone.fromString("Plexamp:Chill Beats|https://listen.plex.tv/test"))
        .isEqualTo(toneWithUri)
  }

  @Test
  fun `plexamp direct server configured picks random track url from playlist`() {
    val config = PlexServerConfig(serverUrl = "http://localhost:32400", plexToken = "token")
    every { prefsMock.plexServerConfig() } returns config
    io.mockk.coEvery { clientMock.fetchPlaylistTrackUrlsWithFallback(config, "Morning Chill") } returns
        Result.success(Pair("http://localhost:32400", listOf("http://url1", "http://url2", "http://url3")))

    val disposable =
        plugin.go(
            PluginAlarmData(1, Alarmtone.Plexamp("Morning Chill"), "Alarm"),
            false,
            Observable.just(TargetVolume.FADED_IN),
        )

    io.mockk.coVerify { clientMock.fetchPlaylistTrackUrlsWithFallback(config, "Morning Chill") }
    verify { playerMock.setDataSource(any()) }
    verify { playerMock.startAlarm() }

    disposable.dispose()
    verify { playerMock.stop() }
  }
}
