package org.projectcontinuum.feature.knime.executor.node

import com.sun.net.httpserver.HttpServer
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.projectcontinuum.core.commons.context.CredentialFetcher
import org.projectcontinuum.core.commons.context.ExecutionContext
import org.projectcontinuum.core.commons.context.NodeExecution
import org.projectcontinuum.core.commons.exception.NodeRuntimeException
import org.projectcontinuum.core.commons.utils.NodeOutputWriter
import org.projectcontinuum.feature.knime.executor.config.KnimeExecutorProperties
import org.projectcontinuum.feature.knime.executor.service.KNIMECliService
import org.projectcontinuum.feature.knime.executor.service.ProcessResult
import org.projectcontinuum.feature.knime.executor.service.WorkflowCredential
import org.projectcontinuum.feature.knime.executor.service.WorkflowVariable
import tools.jackson.databind.ObjectMapper
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KNIMEWorkflowExecutorNodeModelTest {

  private lateinit var server: HttpServer
  @Volatile
  private var receivedHeader: String? = null
  @Volatile
  private var receivedUploadHeader: String? = null
  @Volatile
  private var receivedUploadBody: ByteArray? = null
  private lateinit var knimeCliService: KNIMECliService
  private lateinit var nodeModel: KNIMEWorkflowExecutorNodeModel

  @BeforeEach
  fun setUp() {
    receivedHeader = null
    receivedUploadHeader = null
    receivedUploadBody = null
    server = HttpServer.create(InetSocketAddress(0), 0).apply {
      createContext("/workflow.knwf") { exchange ->
        receivedHeader = exchange.requestHeaders.getFirst("x-continuum-user-id")
        val body = "content".toByteArray()
        exchange.sendResponseHeaders(200, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
      }
      createContext("/upload") { exchange ->
        receivedUploadHeader = exchange.requestHeaders.getFirst("x-continuum-user-id")
        receivedUploadBody = exchange.requestBody.use { it.readBytes() }
        exchange.sendResponseHeaders(200, -1)
        exchange.responseBody.close()
      }
      createContext("/upload-fail") { exchange ->
        exchange.sendResponseHeaders(500, -1)
        exchange.responseBody.close()
      }
      start()
    }
    knimeCliService = mockk(relaxed = true)
    nodeModel = KNIMEWorkflowExecutorNodeModel(
      objectMapper = ObjectMapper(),
      knimeCliService = knimeCliService,
      knimeProperties = mockk(relaxed = true)
    )
  }

  @AfterEach
  fun tearDown() {
    server.stop(0)
  }

  @Test
  fun `downloadFromHttp sends the owner header when an owner id is present`() {
    val destination = File.createTempFile("knime-download-test", ".knwf")
    try {
      nodeModel.downloadFromHttp("http://localhost:${server.address.port}/workflow.knwf", destination, "alice")

      assertEquals("alice", receivedHeader)
    } finally {
      destination.delete()
    }
  }

  @Test
  fun `downloadFromHttp omits the owner header when no owner id is present`() {
    val destination = File.createTempFile("knime-download-test", ".knwf")
    try {
      nodeModel.downloadFromHttp("http://localhost:${server.address.port}/workflow.knwf", destination, null)

      assertNull(receivedHeader)
    } finally {
      destination.delete()
    }
  }

  @Test
  fun `uploadExecutionResult sends a multipart body with the status field, file part, and owner header`() {
    val sourceFile = File.createTempFile("knime-upload-test", ".knwf")
    try {
      sourceFile.writeBytes("executed-workflow-bytes".toByteArray())

      nodeModel.uploadExecutionResult(
        sourceFile,
        "http://localhost:${server.address.port}/upload",
        "alice",
        "SUCCESS"
      )

      assertEquals("alice", receivedUploadHeader)
      val body = String(receivedUploadBody!!)
      assertTrue(body.contains("Content-Disposition: form-data; name=\"status\""))
      assertTrue(body.contains("SUCCESS"))
      assertTrue(body.contains("Content-Disposition: form-data; name=\"file\"; filename=\"${sourceFile.name}\""))
      assertTrue(body.contains("executed-workflow-bytes"))
    } finally {
      sourceFile.delete()
    }
  }

  @Test
  fun `uploadExecutionResult omits the owner header when no owner id is present`() {
    val sourceFile = File.createTempFile("knime-upload-test", ".knwf")
    try {
      sourceFile.writeBytes("executed-workflow-bytes".toByteArray())

      nodeModel.uploadExecutionResult(
        sourceFile,
        "http://localhost:${server.address.port}/upload",
        null,
        "FAILED"
      )

      assertNull(receivedUploadHeader)
      assertTrue(String(receivedUploadBody!!).contains("FAILED"))
    } finally {
      sourceFile.delete()
    }
  }

  @Test
  fun `uploadExecutionResult throws when the server responds with a non-2xx status`() {
    val sourceFile = File.createTempFile("knime-upload-test", ".knwf")
    try {
      sourceFile.writeBytes("executed-workflow-bytes".toByteArray())

      assertFailsWith<Exception> {
        nodeModel.uploadExecutionResult(
          sourceFile,
          "http://localhost:${server.address.port}/upload-fail",
          "alice",
          "SUCCESS"
        )
      }
    } finally {
      sourceFile.delete()
    }
  }

  @Test
  fun `determineDestinationName decodes a percent-encoded space in an HTTP URL's file name`() {
    val destinationName = nodeModel.determineDestinationName(
      "http://localhost:${server.address.port}/api/v1/knime-workflows/abc/content/My%20Workflow.knwf"
    )

    assertEquals("My Workflow.knwf", destinationName)
  }

  @Test
  fun `determineDestinationName does not percent-decode a local path`() {
    // Local paths are never decoded: a literal '%' is only replaced by the safe-name sanitizer,
    // and an encoded separator is not turned into a real one.
    assertEquals("100_complete.knwf", nodeModel.determineDestinationName("/tmp/100%complete.knwf"))
    assertEquals("a_2Fb.knwf", nodeModel.determineDestinationName("/tmp/a%2Fb.knwf"))
  }

  private fun assertSafeDestinationName(location: String, expected: String) {
    val destinationName = nodeModel.determineDestinationName(location)
    assertEquals(expected, destinationName)

    val tempDir = File(System.getProperty("java.io.tmpdir"), "knime_workspace_test")
    val resolved = File(tempDir, destinationName)
    assertTrue(resolved.canonicalPath.startsWith(tempDir.canonicalPath + File.separator))
    assertEquals(tempDir.canonicalPath, resolved.canonicalFile.parentFile.path)
  }

  @Test
  fun `determineDestinationName neutralises a percent-encoded command substitution`() {
    assertSafeDestinationName(
      "http://localhost:${server.address.port}/api/v1/knime-workflows/abc/content/%24(id).knwf",
      "__id_.knwf"
    )
  }

  @Test
  fun `determineDestinationName neutralises percent-encoded backticks`() {
    assertSafeDestinationName(
      "http://localhost:${server.address.port}/api/v1/knime-workflows/abc/content/%60id%60.knwf",
      "_id_.knwf"
    )
  }

  @Test
  fun `determineDestinationName keeps only the last component of a percent-encoded traversal`() {
    assertSafeDestinationName(
      "http://localhost:${server.address.port}/api/v1/knime-workflows/abc/content/..%2F..%2Fetc%2Fpasswd",
      "passwd.knwf"
    )
  }

  @Test
  fun `determineDestinationName keeps only the last component of a percent-encoded backslash traversal`() {
    assertSafeDestinationName(
      "http://localhost:${server.address.port}/api/v1/knime-workflows/abc/content/..%5C..%5Cevil.knwf",
      "evil.knwf"
    )
  }

  @Test
  fun `determineDestinationName replaces a percent-encoded newline`() {
    assertSafeDestinationName(
      "http://localhost:${server.address.port}/api/v1/knime-workflows/abc/content/a%0Ab.knwf",
      "a_b.knwf"
    )
  }

  @Test
  fun `determineDestinationName falls back to workflow for a decoded dot-dot name`() {
    assertSafeDestinationName(
      "http://localhost:${server.address.port}/api/v1/knime-workflows/abc/content/%2E%2E",
      "workflow.knwf"
    )
    assertSafeDestinationName(
      "http://localhost:${server.address.port}/api/v1/knime-workflows/abc/content/..%2F",
      "workflow.knwf"
    )
  }

  @Test
  fun `determineDestinationName sanitises shell metacharacters in a local path file name`() {
    assertSafeDestinationName("/tmp/\$(id);`id`\"x\".knwf", "__id___id__x_.knwf")
  }

  @Test
  fun `execute throws when executionUploadUrl is missing`() {
    val sourceWorkflow = File.createTempFile("knime-workflow", ".knwf")
    try {
      sourceWorkflow.writeBytes("dummy".toByteArray())
      val properties = mapOf("workflowLocation" to sourceWorkflow.absolutePath)

      assertFailsWith<NodeRuntimeException> {
        nodeModel.execute(
          properties,
          emptyMap(),
          mockk(relaxed = true),
          mockk(relaxed = true),
          ExecutionContext()
        )
      }
    } finally {
      sourceWorkflow.delete()
    }
  }

  @Test
  fun `execute uploads a FAILED status before throwing when the KNIME process exits non-zero`() {
    every { knimeCliService.executeWorkflow(any(), any(), any(), any(), any(), any()) } returns
      ProcessResult(exitCode = 1, stdout = "", stderr = "boom")

    val sourceWorkflow = File.createTempFile("knime-workflow", ".knwf")
    try {
      sourceWorkflow.writeBytes("dummy".toByteArray())
      val properties = mapOf(
        "workflowLocation" to sourceWorkflow.absolutePath,
        "executionUploadUrl" to "http://localhost:${server.address.port}/upload"
      )

      val thrown = assertFailsWith<NodeRuntimeException> {
        nodeModel.execute(
          properties,
          emptyMap(),
          mockk(relaxed = true),
          mockk(relaxed = true),
          ExecutionContext()
        )
      }

      assertEquals(false, thrown.isRetriable)
      assertTrue(String(receivedUploadBody!!).contains("FAILED"))
    } finally {
      sourceWorkflow.delete()
    }
  }

  @Test
  fun `execute still uploads a FAILED status when the KNIME process throws instead of exiting non-zero`() {
    every { knimeCliService.executeWorkflow(any(), any(), any(), any(), any(), any()) } throws
      RuntimeException("KNIME workflow execution timed out after 300 seconds")

    val sourceWorkflow = File.createTempFile("knime-workflow", ".knwf")
    try {
      sourceWorkflow.writeBytes("dummy".toByteArray())
      val properties = mapOf(
        "workflowLocation" to sourceWorkflow.absolutePath,
        "executionUploadUrl" to "http://localhost:${server.address.port}/upload"
      )

      val thrown = assertFailsWith<NodeRuntimeException> {
        nodeModel.execute(
          properties,
          emptyMap(),
          mockk(relaxed = true),
          mockk(relaxed = true),
          ExecutionContext()
        )
      }

      assertEquals(false, thrown.isRetriable)
      assertTrue(String(receivedUploadBody!!).contains("FAILED"))
    } finally {
      sourceWorkflow.delete()
    }
  }

  @Test
  fun `execute forwards parsed workflow variables to knimeCliService`() {
    val variablesSlot = slot<List<WorkflowVariable>>()
    every {
      knimeCliService.executeWorkflow(any(), any(), any(), any(), capture(variablesSlot), any())
    } returns ProcessResult(exitCode = 0, stdout = "", stderr = "")

    val sourceWorkflow = File.createTempFile("knime-workflow", ".knwf")
    try {
      sourceWorkflow.writeBytes("dummy".toByteArray())
      val properties = mapOf(
        "workflowLocation" to sourceWorkflow.absolutePath,
        "executionUploadUrl" to "http://localhost:${server.address.port}/upload",
        "workflowVariables" to listOf(
          mapOf("name" to "myVar", "value" to "42", "type" to "int")
        )
      )

      nodeModel.execute(
        properties,
        emptyMap(),
        mockk(relaxed = true),
        mockk(relaxed = true),
        ExecutionContext()
      )

      assertEquals(listOf(WorkflowVariable("myVar", "42", "int")), variablesSlot.captured)
    } finally {
      sourceWorkflow.delete()
    }
  }

  @Test
  fun `parseWorkflowVariables returns an empty list when the property is absent`() {
    assertEquals(emptyList(), nodeModel.parseWorkflowVariables(null))
  }

  @Test
  fun `parseWorkflowVariables maps valid entries into WorkflowVariable`() {
    val result = nodeModel.parseWorkflowVariables(
      listOf(
        mapOf("name" to "count", "value" to "3", "type" to "int"),
        mapOf("name" to "label", "value" to "hello", "type" to "String")
      )
    )

    assertEquals(
      listOf(
        WorkflowVariable("count", "3", "int"),
        WorkflowVariable("label", "hello", "String")
      ),
      result
    )
  }

  @Test
  fun `parseWorkflowVariables throws when type is not String, int, or double`() {
    assertFailsWith<NodeRuntimeException> {
      nodeModel.parseWorkflowVariables(listOf(mapOf("name" to "x", "value" to "1", "type" to "boolean")))
    }
  }

  @Test
  fun `parseWorkflowVariables throws when name is blank`() {
    assertFailsWith<NodeRuntimeException> {
      nodeModel.parseWorkflowVariables(listOf(mapOf("name" to "  ", "value" to "1", "type" to "String")))
    }
  }

  @Test
  fun `parseWorkflowVariables throws when a value contains a semicolon`() {
    assertFailsWith<NodeRuntimeException> {
      nodeModel.parseWorkflowVariables(listOf(mapOf("name" to "x", "value" to "a;b", "type" to "String")))
    }
  }

  @Test
  fun `parseWorkflowCredentialRefs returns an empty list when the property is absent`() {
    assertEquals(emptyList(), nodeModel.parseWorkflowCredentialRefs(null))
  }

  @Test
  fun `parseWorkflowCredentialRefs maps valid entries into WorkflowCredentialRef`() {
    val result = nodeModel.parseWorkflowCredentialRefs(
      listOf(
        mapOf("knimeCredentialName" to "dbCred", "credential" to "my-db-credential"),
        mapOf("knimeCredentialName" to "apiCred", "credential" to "my-api-credential")
      )
    )

    assertEquals(
      listOf(
        KNIMEWorkflowExecutorNodeModel.WorkflowCredentialRef("dbCred", "my-db-credential"),
        KNIMEWorkflowExecutorNodeModel.WorkflowCredentialRef("apiCred", "my-api-credential")
      ),
      result
    )
  }

  @Test
  fun `parseWorkflowCredentialRefs throws when an entry is not an object`() {
    assertFailsWith<NodeRuntimeException> {
      nodeModel.parseWorkflowCredentialRefs(listOf("not-an-object"))
    }
  }

  @Test
  fun `parseWorkflowCredentialRefs throws when knimeCredentialName is blank`() {
    assertFailsWith<NodeRuntimeException> {
      nodeModel.parseWorkflowCredentialRefs(listOf(mapOf("knimeCredentialName" to "  ", "credential" to "my-db-credential")))
    }
  }

  @Test
  fun `parseWorkflowCredentialRefs throws when credential is missing`() {
    assertFailsWith<NodeRuntimeException> {
      nodeModel.parseWorkflowCredentialRefs(listOf(mapOf("knimeCredentialName" to "dbCred")))
    }
  }

  @Test
  fun `parseWorkflowCredentialRefs throws when knimeCredentialName contains a semicolon`() {
    assertFailsWith<NodeRuntimeException> {
      nodeModel.parseWorkflowCredentialRefs(listOf(mapOf("knimeCredentialName" to "db;Cred", "credential" to "my-db-credential")))
    }
  }

  @Test
  fun `parseWorkflowCredentialRefs throws on duplicate knimeCredentialName values`() {
    assertFailsWith<NodeRuntimeException> {
      nodeModel.parseWorkflowCredentialRefs(
        listOf(
          mapOf("knimeCredentialName" to "dbCred", "credential" to "cred-a"),
          mapOf("knimeCredentialName" to "dbCred", "credential" to "cred-b")
        )
      )
    }
  }

  @Test
  fun `execute resolves workflow credentials and forwards them to knimeCliService`() {
    val credentialsSlot = slot<List<WorkflowCredential>>()
    every {
      knimeCliService.executeWorkflow(any(), any(), any(), any(), any(), capture(credentialsSlot))
    } returns ProcessResult(exitCode = 0, stdout = "", stderr = "")

    val fakeStore = mapOf("my-db-credential" to mapOf("login" to "alice", "password" to "s3cret"))
    val sourceWorkflow = File.createTempFile("knime-workflow", ".knwf")
    try {
      sourceWorkflow.writeBytes("dummy".toByteArray())
      val properties = mapOf(
        "workflowLocation" to sourceWorkflow.absolutePath,
        "executionUploadUrl" to "http://localhost:${server.address.port}/upload",
        "workflowCredentials" to listOf(
          mapOf("knimeCredentialName" to "dbCred", "credential" to "my-db-credential")
        )
      )

      nodeModel.execute(
        properties,
        emptyMap(),
        mockk(relaxed = true),
        mockk(relaxed = true),
        ExecutionContext(credentialFetcher = CredentialFetcher { name -> fakeStore[name] })
      )

      assertEquals(listOf(WorkflowCredential("dbCred", "alice", "s3cret")), credentialsSlot.captured)
    } finally {
      sourceWorkflow.delete()
    }
  }

  @Test
  fun `execute leaves password null when the resolved credential data has only a login`() {
    val credentialsSlot = slot<List<WorkflowCredential>>()
    every {
      knimeCliService.executeWorkflow(any(), any(), any(), any(), any(), capture(credentialsSlot))
    } returns ProcessResult(exitCode = 0, stdout = "", stderr = "")

    val fakeStore = mapOf("my-db-credential" to mapOf("login" to "alice"))
    val sourceWorkflow = File.createTempFile("knime-workflow", ".knwf")
    try {
      sourceWorkflow.writeBytes("dummy".toByteArray())
      val properties = mapOf(
        "workflowLocation" to sourceWorkflow.absolutePath,
        "executionUploadUrl" to "http://localhost:${server.address.port}/upload",
        "workflowCredentials" to listOf(
          mapOf("knimeCredentialName" to "dbCred", "credential" to "my-db-credential")
        )
      )

      nodeModel.execute(
        properties,
        emptyMap(),
        mockk(relaxed = true),
        mockk(relaxed = true),
        ExecutionContext(credentialFetcher = CredentialFetcher { name -> fakeStore[name] })
      )

      assertEquals(listOf(WorkflowCredential("dbCred", "alice", null)), credentialsSlot.captured)
    } finally {
      sourceWorkflow.delete()
    }
  }

  @Test
  fun `execute calls through with an empty credentials list when workflowCredentials is absent`() {
    val credentialsSlot = slot<List<WorkflowCredential>>()
    every {
      knimeCliService.executeWorkflow(any(), any(), any(), any(), any(), capture(credentialsSlot))
    } returns ProcessResult(exitCode = 0, stdout = "", stderr = "")

    val sourceWorkflow = File.createTempFile("knime-workflow", ".knwf")
    try {
      sourceWorkflow.writeBytes("dummy".toByteArray())
      val properties = mapOf(
        "workflowLocation" to sourceWorkflow.absolutePath,
        "executionUploadUrl" to "http://localhost:${server.address.port}/upload"
      )

      nodeModel.execute(
        properties,
        emptyMap(),
        mockk(relaxed = true),
        mockk(relaxed = true),
        ExecutionContext()
      )

      assertEquals(emptyList(), credentialsSlot.captured)
    } finally {
      sourceWorkflow.delete()
    }
  }

  @Test
  fun `execute throws a NodeRuntimeException naming both credential identifiers when the stored credential cannot be resolved`() {
    val sourceWorkflow = File.createTempFile("knime-workflow", ".knwf")
    try {
      sourceWorkflow.writeBytes("dummy".toByteArray())
      val properties = mapOf(
        "workflowLocation" to sourceWorkflow.absolutePath,
        "executionUploadUrl" to "http://localhost:${server.address.port}/upload",
        "workflowCredentials" to listOf(
          mapOf("knimeCredentialName" to "dbCred", "credential" to "missing-credential")
        )
      )

      val thrown = assertFailsWith<NodeRuntimeException> {
        nodeModel.execute(
          properties,
          emptyMap(),
          mockk(relaxed = true),
          mockk(relaxed = true),
          ExecutionContext(credentialFetcher = CredentialFetcher { null })
        )
      }

      assertTrue(actual = thrown.message.contains(other = "missing-credential"))
      assertTrue(actual = thrown.message.contains(other = "dbCred"))
    } finally {
      sourceWorkflow.delete()
    }
  }

  // --------------------------------------------------------------------------
  // One results folder and one working folder per execution
  // --------------------------------------------------------------------------

  /** Runs [block] with `knime.results.output` set to [resultsFolder], restoring the earlier value afterwards. */
  private fun <T> withResultsOutput(resultsFolder: File, block: () -> T): T {
    val previous = System.getProperty("knime.results.output")
    System.setProperty("knime.results.output", resultsFolder.absolutePath)
    try {
      return block()
    } finally {
      if (previous == null) System.clearProperty("knime.results.output") else System.setProperty("knime.results.output", previous)
    }
  }

  /**
   * Executes the node once for [sourceWorkflow] with [executionContext] and returns the `destinationPath` it wrote to
   * its output port.
   */
  private fun executeAndCaptureDestination(sourceWorkflow: File, executionContext: ExecutionContext): String {
    // Capture the row written to the destinationPath port
    val writtenRow = slot<Map<String, Any>>()
    val portWriter = mockk<NodeOutputWriter.OutputPortWriter>(relaxed = true)
    every { portWriter.write(rowNumber = any(), row = capture(lst = writtenRow)) } returns Unit
    val outputWriter = mockk<NodeOutputWriter>()
    every { outputWriter.createOutputPortWriter(portId = "destinationPath") } returns portWriter

    // Run the node with a KNIME process that succeeds
    every {
      knimeCliService.executeWorkflow(
        workflowPath = any(),
        workspaceDir = any(),
        timeoutSeconds = any(),
        reset = any(),
        variables = any(),
        credentials = any()
      )
    } returns
      ProcessResult(exitCode = 0, stdout = "", stderr = "")
    nodeModel.execute(
      properties = mapOf(
        "workflowLocation" to sourceWorkflow.absolutePath,
        "executionUploadUrl" to "http://localhost:${server.address.port}/upload"
      ),
      inputs = emptyMap(),
      nodeOutputWriter = outputWriter,
      nodeProgressCallback = mockk(relaxed = true),
      executionContext = executionContext
    )
    return writtenRow.captured.getValue(key = "destinationPath").toString()
  }

  @Test
  fun `two executions of the same workflow keep their results in two folders`() {
    // Given one .knwf, a results location in a temp folder, and two named executions of the same node
    val sourceWorkflow = File.createTempFile("knime-workflow", ".knwf").apply { writeBytes(array = "dummy".toByteArray()) }
    val resultsFolder = kotlin.io.path.createTempDirectory(prefix = "knime-results-test").toFile()
    val firstExecution = NodeExecution(
      workflowId = "wf-1", nodeId = "knime_1", folderName = "20261203T142501123Z-6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b"
    )
    val secondExecution = firstExecution.copy(folderName = "20261203T142502456Z-0a1b2c3d-4e5f-4a6b-9c7d-8e9f0a1b2c3d")
    val tempBaseDir = File(System.getProperty("java.io.tmpdir"))
    try {
      // When the node runs once for each execution
      val (firstDestination, secondDestination) = withResultsOutput(resultsFolder = resultsFolder) {
        executeAndCaptureDestination(sourceWorkflow = sourceWorkflow, executionContext = ExecutionContext(nodeExecution = firstExecution)) to
          executeAndCaptureDestination(sourceWorkflow = sourceWorkflow, executionContext = ExecutionContext(nodeExecution = secondExecution))
      }

      // Then each wrote its own file below <results>/<workflowId>/<nodeId>/<execution folder>, and both still exist
      val expectedFirst = File(resultsFolder, "wf-1/knime_1/${firstExecution.folderName}/${sourceWorkflow.name}").canonicalPath
      val expectedSecond = File(resultsFolder, "wf-1/knime_1/${secondExecution.folderName}/${sourceWorkflow.name}").canonicalPath
      assertEquals(expected = expectedFirst, actual = File(firstDestination).canonicalPath)
      assertEquals(expected = expectedSecond, actual = File(secondDestination).canonicalPath)
      assertTrue(actual = File(firstDestination).exists())
      assertTrue(actual = File(secondDestination).exists())
      // and both working folders, named after the execution folders, were deleted
      assertFalse(actual = File(tempBaseDir, "knime_workspace_${firstExecution.folderName}").exists())
      assertFalse(actual = File(tempBaseDir, "knime_workspace_${secondExecution.folderName}").exists())
    } finally {
      sourceWorkflow.delete()
      resultsFolder.deleteRecursively()
    }
  }

  @Test
  fun `without execution information the results go to the configured folder as before`() {
    // Given a context without execution information (as in tests or with an older platform starter)
    val sourceWorkflow = File.createTempFile("knime-workflow", ".knwf").apply { writeBytes(array = "dummy".toByteArray()) }
    val resultsFolder = kotlin.io.path.createTempDirectory(prefix = "knime-results-test").toFile()
    try {
      // When the node runs
      val destination = withResultsOutput(resultsFolder = resultsFolder) {
        executeAndCaptureDestination(sourceWorkflow = sourceWorkflow, executionContext = ExecutionContext())
      }

      // Then the file is copied straight into the configured folder
      assertEquals(
        expected = File(resultsFolder, sourceWorkflow.name).canonicalPath,
        actual = File(destination).canonicalPath
      )
    } finally {
      sourceWorkflow.delete()
      resultsFolder.deleteRecursively()
    }
  }

  @Test
  fun `the working folder of an execution is deleted when the KNIME process fails too`() {
    // Given a named execution whose KNIME process exits non-zero
    every {
      knimeCliService.executeWorkflow(
        workflowPath = any(),
        workspaceDir = any(),
        timeoutSeconds = any(),
        reset = any(),
        variables = any(),
        credentials = any()
      )
    } returns
      ProcessResult(exitCode = 1, stdout = "", stderr = "boom")
    val sourceWorkflow = File.createTempFile("knime-workflow", ".knwf").apply { writeBytes(array = "dummy".toByteArray()) }
    val execution = NodeExecution(
      workflowId = "wf-1", nodeId = "knime_1", folderName = "20261203T142503789Z-1b2c3d4e-5f6a-4b7c-8d9e-0f1a2b3c4d5e"
    )
    try {
      // When the node runs, then it fails
      assertFailsWith<NodeRuntimeException> {
        nodeModel.execute(
          properties = mapOf(
            "workflowLocation" to sourceWorkflow.absolutePath,
            "executionUploadUrl" to "http://localhost:${server.address.port}/upload"
          ),
          inputs = emptyMap(),
          nodeOutputWriter = mockk(relaxed = true),
          nodeProgressCallback = mockk(relaxed = true),
          executionContext = ExecutionContext(nodeExecution = execution)
        )
      }

      // and its working folder is gone
      assertFalse(actual = File(System.getProperty("java.io.tmpdir"), "knime_workspace_${execution.folderName}").exists())
    } finally {
      sourceWorkflow.delete()
    }
  }
}
