package org.projectcontinuum.core.knime.scheduler.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient

/**
 * Configuration of the HTTP client the scheduler uses to call the api-server and the credentials server.
 *
 * The client has a 30 second connect timeout and a 30 second read timeout, so a hung downstream service fails
 * the request instead of blocking the scheduler indefinitely. This replaces the former `RestTemplate`-based
 * configuration; `RestTemplate` is deprecated in Spring Framework 7.1 in favour of the fluent `RestClient` API.
 */
@Configuration
class ApiServerRestClientConfig {

  companion object {
    /** Connect and read timeout of the scheduler's HTTP client, in milliseconds. */
    const val TIMEOUT_MILLIS = 30_000
  }

  /** Creates the [RestClient] bean (named `apiServerRestClient`) with the configured timeouts. */
  @Bean
  fun apiServerRestClient(): RestClient = RestClient.builder()
    .requestFactory(createRequestFactory())
    .build()

  /** Builds the request factory with the connect and read timeouts; separate so the timeouts are in one place. */
  internal fun createRequestFactory(): SimpleClientHttpRequestFactory {
    // Both timeouts come from the same constant so they can never drift apart.
    return SimpleClientHttpRequestFactory().apply {
      setConnectTimeout(TIMEOUT_MILLIS)
      setReadTimeout(TIMEOUT_MILLIS)
    }
  }
}
