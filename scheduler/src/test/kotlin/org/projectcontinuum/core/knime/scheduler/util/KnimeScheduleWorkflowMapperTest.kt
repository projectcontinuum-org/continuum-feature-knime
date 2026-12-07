package org.projectcontinuum.core.knime.scheduler.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.projectcontinuum.core.commons.model.ContinuumWorkflowModel
import org.projectcontinuum.core.commons.model.WORKFLOW_SUPPORTED_VERSION_MAX
import org.projectcontinuum.core.commons.validation.NodeIdRule
import org.projectcontinuum.core.knime.scheduler.model.KnimeWorkflowCredentialRef
import org.projectcontinuum.core.knime.scheduler.model.KnimeWorkflowVariable
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.util.UUID

class KnimeScheduleWorkflowMapperTest {

  @Test
  fun `toWorkflowModel builds a single-node DAG pointing at the given content URL`() {
    val knimeWorkflowId = UUID.randomUUID()
    val contentUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/content"
    val executionUploadUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/executions"

    val model = KnimeScheduleWorkflowMapper.toWorkflowModel(
      name = "Nightly run",
      contentUrl = contentUrl,
      executionUploadUrl = executionUploadUrl,
      resetWorkflow = true,
      timeoutSeconds = 600
    )

    assertEquals(1, model.nodes.size)
    val node = model.nodes[0]
    assertEquals(KnimeScheduleWorkflowMapper.KNIME_EXECUTOR_NODE_MODEL, node.data.nodeModel)
    assertEquals(contentUrl, node.data.properties["workflowLocation"])
    assertEquals(executionUploadUrl, node.data.properties["executionUploadUrl"])
    assertEquals(600L, node.data.properties["timeoutSeconds"])
    assertEquals(true, node.data.properties["resetWorkflow"])
  }

  @Test
  fun `toWorkflowModel produces a node the workflow editor can actually render`() {
    val knimeWorkflowId = UUID.randomUUID()

    val model = KnimeScheduleWorkflowMapper.toWorkflowModel(
      name = "Nightly run",
      contentUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/content",
      executionUploadUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/executions",
      resetWorkflow = false,
      timeoutSeconds = 300
    )

    val node = model.nodes[0]
    // React Flow's nodeTypes map only recognizes "BaseNode" — anything else falls back to the
    // unstyled default node, which is what made this render incorrectly in the UI.
    assertEquals("BaseNode", node.type)
    assertTrue(node.data.inputs!!.isEmpty())
    assertTrue(node.data.outputs!!.containsKey("destinationPath"))
    assertEquals("text/plain", node.data.outputs!!["destinationPath"]?.contentType)
    assertFalse(node.data.icon.isNullOrBlank())
    assertFalse(node.data.subTitle.isNullOrBlank())
    assertTrue(node.data.propertiesUISchema.isNotEmpty())
  }

  @Test
  fun `isKnimeExecutorWorkflow is true only when a node uses the KNIME executor node model`() {
    val knimeWorkflowId = UUID.randomUUID()
    val knimeModel = KnimeScheduleWorkflowMapper.toWorkflowModel(
      name = "Nightly run",
      contentUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/content",
      executionUploadUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/executions",
      resetWorkflow = false,
      timeoutSeconds = 300
    )

    assertTrue(KnimeScheduleWorkflowMapper.isKnimeExecutorWorkflow(model = knimeModel))
    assertFalse(KnimeScheduleWorkflowMapper.isKnimeExecutorWorkflow(model = genericWorkflowModel()))
  }

  @Test
  fun `extractKnimeWorkflowId parses the workflow id back out of the content URL`() {
    val knimeWorkflowId = UUID.randomUUID()
    val model = KnimeScheduleWorkflowMapper.toWorkflowModel(
      name = "Nightly run",
      contentUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/content",
      executionUploadUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/executions",
      resetWorkflow = false,
      timeoutSeconds = 300
    )

    assertEquals(knimeWorkflowId, KnimeScheduleWorkflowMapper.extractKnimeWorkflowId(model = model))
  }

  @Test
  fun `extractKnimeWorkflowId returns null for a non-KNIME workflow`() {
    assertNull(KnimeScheduleWorkflowMapper.extractKnimeWorkflowId(model = genericWorkflowModel()))
  }

  @Test
  fun `extractResetWorkflow and extractTimeoutSeconds read back the node properties`() {
    val knimeWorkflowId = UUID.randomUUID()
    val model = KnimeScheduleWorkflowMapper.toWorkflowModel(
      name = "Nightly run",
      contentUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/content",
      executionUploadUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/executions",
      resetWorkflow = true,
      timeoutSeconds = 900
    )

    assertTrue(KnimeScheduleWorkflowMapper.extractResetWorkflow(model))
    assertEquals(900L, KnimeScheduleWorkflowMapper.extractTimeoutSeconds(model))
  }

  @Test
  fun `extractResetWorkflow and extractTimeoutSeconds fall back to defaults for a non-KNIME workflow`() {
    val genericModel = genericWorkflowModel()

    assertFalse(KnimeScheduleWorkflowMapper.extractResetWorkflow(genericModel))
    assertEquals(300L, KnimeScheduleWorkflowMapper.extractTimeoutSeconds(genericModel))
  }

  @Test
  fun `toWorkflowModel embeds workflow variables and credentials, extract helpers read them back`() {
    val knimeWorkflowId = UUID.randomUUID()
    val variables = listOf(KnimeWorkflowVariable(name = "foo", value = "bar", type = "String"))
    val credentials = listOf(KnimeWorkflowCredentialRef(knimeCredentialName = "db", credential = "my-stored-cred"))

    val model = KnimeScheduleWorkflowMapper.toWorkflowModel(
      name = "Nightly run",
      contentUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/content",
      executionUploadUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/executions",
      resetWorkflow = false,
      timeoutSeconds = 300,
      workflowVariables = variables,
      workflowCredentials = credentials
    )

    assertEquals(variables, KnimeScheduleWorkflowMapper.extractWorkflowVariables(model))
    assertEquals(credentials, KnimeScheduleWorkflowMapper.extractWorkflowCredentials(model))
  }

  @Test
  fun `extractWorkflowVariables and extractWorkflowCredentials default to empty lists when absent`() {
    val knimeWorkflowId = UUID.randomUUID()
    val model = KnimeScheduleWorkflowMapper.toWorkflowModel(
      name = "Nightly run",
      contentUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/content",
      executionUploadUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/executions",
      resetWorkflow = false,
      timeoutSeconds = 300
    )
    val genericModel = genericWorkflowModel()

    assertTrue(KnimeScheduleWorkflowMapper.extractWorkflowVariables(model).isEmpty())
    assertTrue(KnimeScheduleWorkflowMapper.extractWorkflowCredentials(model).isEmpty())
    assertTrue(KnimeScheduleWorkflowMapper.extractWorkflowVariables(genericModel).isEmpty())
    assertTrue(KnimeScheduleWorkflowMapper.extractWorkflowCredentials(genericModel).isEmpty())
  }

  @Test
  fun `toWorkflowModel stamps the supported workflow format version and has no workflow id`() {
    // Given a KNIME schedule workflow built by the mapper
    val knimeWorkflowId = UUID.randomUUID()

    // When the mapper builds it
    val model = KnimeScheduleWorkflowMapper.toWorkflowModel(
      name = "Nightly run",
      contentUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/content",
      executionUploadUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/executions",
      resetWorkflow = false,
      timeoutSeconds = 300
    )

    // Then it declares the format version the api-server accepts, and its JSON has no workflow-level "id"
    assertEquals(WORKFLOW_SUPPORTED_VERSION_MAX, model.version)
    val json = jacksonObjectMapper().valueToTree<JsonNode>(model)
    assertFalse(json.has("id"))
    assertEquals(WORKFLOW_SUPPORTED_VERSION_MAX, json.get("version").asInt())
  }

  @Test
  fun `toWorkflowModel gives the node an id the api-server accepts and keeps the KNIME workflow id in the content URL`() {
    // Given a KNIME workflow with a UUID id (which contains dashes and is therefore not a valid node id)
    val knimeWorkflowId = UUID.randomUUID()

    // When the mapper builds the schedule workflow
    val model = KnimeScheduleWorkflowMapper.toWorkflowModel(
      name = "Nightly run",
      contentUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/content",
      executionUploadUrl = "http://localhost:8085/api/v1/knime-workflows/$knimeWorkflowId/executions",
      resetWorkflow = false,
      timeoutSeconds = 300
    )

    // Then the node id follows the platform's node-id rule (the api-server rejects the schedule otherwise) ...
    val nodeId = model.nodes.single().id
    assertEquals(KnimeScheduleWorkflowMapper.KNIME_EXECUTOR_NODE_ID, nodeId)
    assertTrue(NodeIdRule.isValid(nodeId = nodeId), "node id '$nodeId' must follow ${NodeIdRule.PATTERN_TEXT}")
    // ... and the KNIME workflow is still found through the content URL, not through the node id
    assertEquals(knimeWorkflowId, KnimeScheduleWorkflowMapper.extractKnimeWorkflowId(model = model))
  }

  /** A minimal non-KNIME workflow: no executor node, so every KNIME extract helper must fall back to its default. */
  private fun genericWorkflowModel(): ContinuumWorkflowModel = ContinuumWorkflowModel(
    version = WORKFLOW_SUPPORTED_VERSION_MAX,
    name = "Generic workflow",
    nodes = emptyList()
  )
}
