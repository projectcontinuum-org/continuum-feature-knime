package org.projectcontinuum.core.knime.scheduler.client

import org.projectcontinuum.core.commons.model.ContinuumWorkflowModel
import org.projectcontinuum.core.knime.scheduler.exception.KnimeWorkflowScheduleNotFoundException
import org.projectcontinuum.core.knime.scheduler.exception.KnimeWorkflowScheduleRequestInvalidException
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.http.MediaType
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient
import org.springframework.web.util.UriComponentsBuilder
import java.time.Instant
import java.util.UUID

private const val USER_ID_HEADER = "x-continuum-user-id"

data class CreateWorkflowScheduleApiRequest(
  val name: String,
  val cronExpression: String,
  val timeZone: String? = null,
  val continuumWorkflowModel: ContinuumWorkflowModel
)

data class WorkflowScheduleApiResponse(
  val scheduleId: UUID,
  val name: String,
  val ownedBy: String,
  val cronExpression: String,
  val timeZone: String?,
  val paused: Boolean,
  val nextRunTimes: List<Instant>,
  val createdAt: Instant,
  val updatedAt: Instant,
  val continuumWorkflowModel: ContinuumWorkflowModel
)

/**
 * Client for managing workflow schedules through the api-server's generic schedule API.
 *
 * Creates, lists, gets, pauses, unpauses, triggers and deletes schedules by calling the api-server's
 * `/api/v1/workflow/schedule` endpoints. Every call carries the caller's tenant id in the `x-continuum-user-id`
 * header. Uses the shared `RestClient` bean configured in
 * [org.projectcontinuum.core.knime.scheduler.config.ApiServerRestClientConfig].
 *
 * Error handling mirrors the previous RestTemplate-based implementation:
 * - A 400 (Bad Request) on create becomes a [KnimeWorkflowScheduleRequestInvalidException].
 * - A 404 (Not Found) on get/pause/unpause/trigger becomes `null` or a [KnimeWorkflowScheduleNotFoundException].
 */
@Component
class WorkflowScheduleApiClient(
  private val apiServerRestClient: RestClient,
  @Value("\${continuum.core.knime-scheduler.api-server-base-url}") private val baseUrl: String
) {

  /** Creates a schedule; a 400 response is rethrown as [KnimeWorkflowScheduleRequestInvalidException]. */
  fun createSchedule(request: CreateWorkflowScheduleApiRequest, ownedBy: String): WorkflowScheduleApiResponse {
    try {
      val response = apiServerRestClient.post()
        .uri("$baseUrl/api/v1/workflow/schedule")
        .contentType(MediaType.APPLICATION_JSON)
        .header(USER_ID_HEADER, ownedBy)
        .body(request)
        .retrieve()
        .body(WorkflowScheduleApiResponse::class.java)
      // RestClient returns a nullable body; treat a missing body as a client error rather than
      // letting a null pointer surface downstream.
      return response ?: throw KnimeWorkflowScheduleRequestInvalidException(message = "Empty response creating schedule")
    } catch (ex: HttpClientErrorException.BadRequest) {
      throw KnimeWorkflowScheduleRequestInvalidException(message = "Invalid schedule request: ${ex.message}")
    }
  }

  /** Lists all schedules owned by [ownedBy]; returns an empty list if the response body is empty. */
  fun listSchedules(ownedBy: String): List<WorkflowScheduleApiResponse> {
    val response = apiServerRestClient.get()
      .uri("$baseUrl/api/v1/workflow/schedule")
      .header(USER_ID_HEADER, ownedBy)
      .retrieve()
      .body(Array<WorkflowScheduleApiResponse>::class.java)
    return response?.toList() ?: emptyList()
  }

  /** Gets a single schedule; returns null on 404 (schedule not found for this owner). */
  fun getSchedule(ownedBy: String, scheduleId: UUID): WorkflowScheduleApiResponse? {
    return try {
      apiServerRestClient.get()
        .uri("$baseUrl/api/v1/workflow/schedule/$scheduleId")
        .header(USER_ID_HEADER, ownedBy)
        .retrieve()
        .body(WorkflowScheduleApiResponse::class.java)
    } catch (ex: HttpClientErrorException.NotFound) {
      null
    }
  }

  /** Pauses a schedule; a 404 is rethrown as [KnimeWorkflowScheduleNotFoundException]. */
  fun pauseSchedule(ownedBy: String, scheduleId: UUID, note: String?) {
    exchangeVoidOrThrow(noteUrl("$baseUrl/api/v1/workflow/schedule/$scheduleId/pause", note), ownedBy)
  }

  /** Unpauses a schedule; a 404 is rethrown as [KnimeWorkflowScheduleNotFoundException]. */
  fun unpauseSchedule(ownedBy: String, scheduleId: UUID, note: String?) {
    exchangeVoidOrThrow(noteUrl("$baseUrl/api/v1/workflow/schedule/$scheduleId/unpause", note), ownedBy)
  }

  private fun noteUrl(url: String, note: String?): String =
    UriComponentsBuilder.fromUriString(url)
      .apply { note?.let { queryParam("note", it) } }
      .toUriString()

  /** Triggers a schedule immediately; a 404 is rethrown as [KnimeWorkflowScheduleNotFoundException]. */
  fun triggerNow(ownedBy: String, scheduleId: UUID) {
    exchangeVoidOrThrow("$baseUrl/api/v1/workflow/schedule/$scheduleId/trigger", ownedBy)
  }

  /** Deletes a schedule; a 404 is rethrown as [KnimeWorkflowScheduleNotFoundException]. */
  fun deleteSchedule(ownedBy: String, scheduleId: UUID) {
    try {
      apiServerRestClient.delete()
        .uri("$baseUrl/api/v1/workflow/schedule/$scheduleId")
        .header(USER_ID_HEADER, ownedBy)
        .retrieve()
        .toBodilessEntity()
    } catch (ex: HttpClientErrorException.NotFound) {
      throw KnimeWorkflowScheduleNotFoundException(message = "Schedule $scheduleId not found for owner $ownedBy")
    }
  }

  /**
   * Performs a POST that returns no body; a 404 is rethrown as [KnimeWorkflowScheduleNotFoundException].
   * Used by pause, unpause and triggerNow.
   */
  private fun exchangeVoidOrThrow(url: String, ownedBy: String) {
    try {
      apiServerRestClient.post()
        .uri(url)
        .header(USER_ID_HEADER, ownedBy)
        .retrieve()
        .toBodilessEntity()
    } catch (ex: HttpClientErrorException.NotFound) {
      throw KnimeWorkflowScheduleNotFoundException(message = "Schedule not found for owner $ownedBy")
    }
  }
}
