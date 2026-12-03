package com.better.alarm

import com.better.alarm.logger.Logger
import com.better.alarm.plexamp.PlexApiClient
import com.better.alarm.plexamp.PlexServerConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class PlexApiClientTest {
  private val client = PlexApiClient(Logger.create())

  @Test
  fun `PlexServerConfig validity check`() {
    val invalidConfig = PlexServerConfig(serverUrl = "", plexToken = "")
    assertThat(invalidConfig.isValid).isFalse()

    val validConfig = PlexServerConfig(serverUrl = "http://192.168.1.100:32400", plexToken = "abc123token")
    assertThat(validConfig.isValid).isTrue()

    val candidateConfig = PlexServerConfig(serverUrl = "", plexToken = "abc123token", candidateUrls = listOf("http://192.168.1.100:32400"))
    assertThat(candidateConfig.isValid).isTrue()
  }
}
