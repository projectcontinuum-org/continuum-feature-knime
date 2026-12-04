package org.projectcontinuum.feature.knime.executor.node

import org.projectcontinuum.core.commons.context.NodeExecution
import org.projectcontinuum.core.commons.exception.NodeRuntimeException
import java.io.File
import java.util.UUID

/**
 * Decides where one execution of the KNIME Workflow Executor keeps its files: the results folder the executed
 * `.knwf` is copied to, and the temporary working folder KNIME runs in.
 *
 * The platform gives every attempt of a node (first run, retry, loop iteration) its own execution folder and tells
 * the node about it through `ExecutionContext.nodeExecution`. Using the same names here keeps the results of two
 * executions apart: without them, two runs of the same `.knwf` would copy to the same file and the second would
 * overwrite the first.
 * - With a [NodeExecution]: results in `<outputLocation>/<workflowId>/<nodeId>/<folderName>`, working folder
 *   `<tmp>/knime_workspace_<folderName>`.
 * - Without one (a test, or a worker on an older platform starter): results in `<outputLocation>` and working folder
 *   `<tmp>/knime_workspace_<random uuid>`, exactly as before.
 *
 * The node never cleans up the results folders; operators manage that disk. Pure apart from resolving canonical
 * paths, so it is tested on its own.
 */
object KnimeExecutionFolders {

  /** Prefix of the temporary working folder of one execution. */
  private const val WORKING_FOLDER_PREFIX = "knime_workspace_"

  /** Prefix of an object-storage results location, joined with `/` instead of the local file separator. */
  private const val S3_PREFIX = "s3://"

  /**
   * The results location of this execution, below [outputLocation].
   *
   * For a local path the resolved folder must stay strictly inside [outputLocation] (canonically, so `..` or a
   * separator in an id cannot climb out); otherwise the node fails non-retriably, because a retry would compute the
   * same path. An `s3://` location is joined with `/` and checked by its upload code.
   *
   * @param outputLocation The worker's configured results location (`knime.results.output` / `KNIME_RESULTS_OUTPUT`).
   * @param nodeExecution The execution this attempt is, or null when the node is not run by a worker.
   * @return The location the executed workflow is copied to.
   * @throws NodeRuntimeException (not retriable) when the per-execution folder would leave [outputLocation].
   */
  fun resultsLocation(outputLocation: String, nodeExecution: NodeExecution?): String {
    // Without execution information keep the location the node always used
    if (nodeExecution == null) {
      return outputLocation
    }
    val segments = listOf(nodeExecution.workflowId, nodeExecution.nodeId, nodeExecution.folderName)

    // Object storage keys are joined with "/"; the upload code decides what it supports
    if (outputLocation.startsWith(prefix = S3_PREFIX)) {
      return (listOf(outputLocation.trimEnd('/')) + segments).joinToString(separator = "/")
    }

    // A local folder: resolve it and make sure it stays strictly inside the configured location
    val baseFolder = File(outputLocation).canonicalFile
    val resultsFolder = File(outputLocation, segments.joinToString(separator = File.separator)).canonicalFile
    val staysInside = resultsFolder.toPath().startsWith(baseFolder.toPath()) && resultsFolder != baseFolder
    if (!staysInside) {
      throw NodeRuntimeException(
        isRetriable = false,
        workflowId = nodeExecution.workflowId,
        nodeId = nodeExecution.nodeId,
        message = "The results folder of this execution would leave the configured results location " +
          "'$outputLocation': ${resultsFolder.path}"
      )
    }
    return resultsFolder.absolutePath
  }

  /**
   * The temporary working folder of this execution, directly inside [tempBaseDir]. It is not created here.
   *
   * @param tempBaseDir The system temporary folder.
   * @param nodeExecution The execution this attempt is, or null when the node is not run by a worker.
   * @return `<tempBaseDir>/knime_workspace_<folderName>`, or `knime_workspace_<random uuid>` without [nodeExecution].
   * @throws NodeRuntimeException (not retriable) when the folder name would not be a direct child of [tempBaseDir].
   */
  fun workingFolder(tempBaseDir: File, nodeExecution: NodeExecution?): File {
    // The execution folder name is unique per attempt; without it a random UUID keeps runs apart as before
    val uniquePart = nodeExecution?.folderName ?: UUID.randomUUID().toString()
    val workingFolder = File(tempBaseDir, "$WORKING_FOLDER_PREFIX$uniquePart")

    // The folder is deleted recursively after the run, so it must never resolve anywhere but inside the temp folder
    val isDirectChild = workingFolder.canonicalFile.parentFile == tempBaseDir.canonicalFile
    if (!isDirectChild) {
      throw NodeRuntimeException(
        isRetriable = false,
        workflowId = nodeExecution?.workflowId ?: "",
        nodeId = nodeExecution?.nodeId ?: "",
        message = "The working folder of this execution would leave the temporary folder: ${workingFolder.path}"
      )
    }
    return workingFolder
  }
}
