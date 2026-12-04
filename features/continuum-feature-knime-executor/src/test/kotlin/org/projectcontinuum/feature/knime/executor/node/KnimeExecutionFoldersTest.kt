package org.projectcontinuum.feature.knime.executor.node

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.projectcontinuum.core.commons.context.NodeExecution
import org.projectcontinuum.core.commons.exception.NodeRuntimeException
import java.io.File
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Where one execution of the KNIME Workflow Executor keeps its files: one results folder and one working folder per
 * execution when the platform names the execution, and the earlier locations when it does not.
 */
class KnimeExecutionFoldersTest {

  @TempDir
  lateinit var tempRoot: Path

  private val executionFolder = "20261203T142501123Z-6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b"

  private fun execution(
    workflowId: String = "wf-1",
    nodeId: String = "knime_1",
    folderName: String = executionFolder
  ) = NodeExecution(workflowId = workflowId, nodeId = nodeId, folderName = folderName)

  @Test
  fun `results go to a folder per execution below the configured location`() {
    // Given a configured local results location and a named execution
    val outputLocation = tempRoot.resolve("results").toString()

    // When the results location is resolved
    val location = KnimeExecutionFolders.resultsLocation(outputLocation = outputLocation, nodeExecution = execution())

    // Then it is <outputLocation>/<workflowId>/<nodeId>/<execution folder>
    val expected = File(outputLocation, "wf-1/knime_1/$executionFolder").canonicalFile.absolutePath
    assertEquals(expected = expected, actual = location)
  }

  @Test
  fun `without execution information the configured location is used as before`() {
    // Given no execution information (a unit test, or a worker on an older platform starter)
    val outputLocation = tempRoot.resolve("results").toString()

    // Then the location is unchanged
    val location = KnimeExecutionFolders.resultsLocation(outputLocation = outputLocation, nodeExecution = null)
    assertEquals(expected = outputLocation, actual = location)
  }

  @Test
  fun `a scheduled run's workflow id with colons is kept in the folder name`() {
    // Given the id shape Temporal gives a scheduled run
    val scheduledWorkflowId = "1d0f3c52-7a3b-4c8e-9d4f-2b6a8e1f0c3d-2026-11-22T01:00:00Z"
    val outputLocation = tempRoot.resolve("results").toString()

    // When the results location is resolved
    val location = KnimeExecutionFolders.resultsLocation(
      outputLocation = outputLocation,
      nodeExecution = execution(workflowId = scheduledWorkflowId)
    )

    // Then the id is used unchanged as a folder
    assertTrue(
      actual = location.contains(other = "$scheduledWorkflowId${File.separator}knime_1"),
      message = location
    )
  }

  @Test
  fun `two executions of the same node get two results folders`() {
    // Given two executions of the same node in the same run
    val outputLocation = tempRoot.resolve("results").toString()
    val first = KnimeExecutionFolders.resultsLocation(outputLocation = outputLocation, nodeExecution = execution())
    val second = KnimeExecutionFolders.resultsLocation(
      outputLocation = outputLocation,
      nodeExecution = execution(folderName = "20261203T142502456Z-0a1b2c3d-4e5f-4a6b-9c7d-8e9f0a1b2c3d")
    )

    // Then they do not share a folder
    assertNotEquals(illegal = first, actual = second)
  }

  @Test
  fun `a results folder that would leave the configured location is refused as final`() {
    // Given execution information whose ids would climb out of the results location
    val outputLocation = tempRoot.resolve("results").toString()
    val escaping = execution(workflowId = "..", nodeId = "..", folderName = "..")

    // When the location is resolved, then the node fails without retry
    val failure = assertFailsWith<NodeRuntimeException> {
      KnimeExecutionFolders.resultsLocation(outputLocation = outputLocation, nodeExecution = escaping)
    }
    assertFalse(actual = failure.isRetriable)
  }

  @Test
  fun `an object storage location is joined with slashes`() {
    // Given an s3 results location
    val location = KnimeExecutionFolders.resultsLocation(outputLocation = "s3://bucket/results/", nodeExecution = execution())

    // Then the execution folder is appended as key segments
    assertEquals(expected = "s3://bucket/results/wf-1/knime_1/$executionFolder", actual = location)
  }

  @Test
  fun `the working folder is named after the execution folder`() {
    // Given a named execution
    val tempBaseDir = tempRoot.toFile()

    // When the working folder is resolved, then it is knime_workspace_<execution folder> directly in the temp folder
    val workingFolder = KnimeExecutionFolders.workingFolder(tempBaseDir = tempBaseDir, nodeExecution = execution())
    assertEquals(expected = File(tempBaseDir, "knime_workspace_$executionFolder"), actual = workingFolder)
  }

  @Test
  fun `without execution information the working folder gets a random name as before`() {
    // Given no execution information
    val tempBaseDir = tempRoot.toFile()

    // When two working folders are resolved
    val first = KnimeExecutionFolders.workingFolder(tempBaseDir = tempBaseDir, nodeExecution = null)
    val second = KnimeExecutionFolders.workingFolder(tempBaseDir = tempBaseDir, nodeExecution = null)

    // Then both are knime_workspace_<uuid> and differ
    assertTrue(actual = first.name.startsWith(prefix = "knime_workspace_"), message = first.name)
    assertNotEquals(illegal = first, actual = second)
  }

  @Test
  fun `a working folder that would leave the temporary folder is refused as final`() {
    // Given an execution folder name with a path in it
    val escaping = execution(folderName = "x/../../escape")

    // Then the node fails without retry instead of deleting something outside the temp folder later
    val failure = assertFailsWith<NodeRuntimeException> {
      KnimeExecutionFolders.workingFolder(tempBaseDir = tempRoot.toFile(), nodeExecution = escaping)
    }
    assertFalse(actual = failure.isRetriable)
  }
}
