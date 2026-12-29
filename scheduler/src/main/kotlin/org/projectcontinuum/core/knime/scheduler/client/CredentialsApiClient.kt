package org.projectcontinuum.core.knime.scheduler.client

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient

private const val USER_ID_HEADER = "x-continuum-user-id"

data class CredentialSummaryResponse(val name: String, val type: String)

/**
 * Client for listing credentials from the credentials server.
 *
 * Calls the credentials server's `GET /api/v1/credentials/type/{type}` endpoint, scoped to the caller's tenant
 * through the `x-continuum-user-id` header. Uses the shared `RestClient` bean configured in
 * [org.projectcontinuum.core.knime.scheduler.config.ApiServerRestClientConfig].
 */
@Component
class CredentialsApiClient(
  private val apiServerRestClient: RestClient,
  @Value("\${continuum.core.knime-scheduler.credentials-server-base-url}") private val baseUrl: String
) {

  /** Lists all credentials of [type] owned by [ownedBy]. Returns an empty list if the response body is empty. */
  fun listByType(ownedBy: String, type: String): List<CredentialSummaryResponse> {
    val response = apiServerRestClient.get()
      .uri("$baseUrl/api/v1/credentials/type/$type")
      .header(USER_ID_HEADER, ownedBy)
      .retrieve()
      .body(Array<CredentialSummaryResponse>::class.java)
    return response?.toList() ?: emptyList()
  }
}
