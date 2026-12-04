# continuum-feature-knime v0.0.4

Built against `continuumPlatformVersion=0.0.23`.

## Highlights

### Every execution of the KNIME Workflow Executor keeps its results in its own folder

The platform now gives every attempt of a node (first run, retry, loop iteration) its own execution folder and tells the node about it (`ExecutionContext.nodeExecution`, new in `continuum-commons` 0.0.23). The KNIME Workflow Executor uses it to keep the files of different executions apart:

- The executed `.knwf` is copied to `<results location>/<workflowId>/<nodeId>/<execution folder>/<file>.knwf` instead of `<results location>/<file>.knwf`, so two runs of the same workflow no longer overwrite each other's result; both copies stay. The `destinationPath` output names the new path. The results location is still `knime.results.output` / `KNIME_RESULTS_OUTPUT` (default `<tmpdir>/knime-results`).
- The temporary working folder is `<tmpdir>/knime_workspace_<execution folder>` and is still deleted after success and after failure.
- When the node runs without execution information (unit tests, or a worker on an older platform starter), it behaves as before: `<results location>/<file>.knwf` and `knime_workspace_<random uuid>`.
- A per-execution results folder that would resolve outside the results location fails the node without retry.
- A relative results location (for example `KNIME_RESULTS_OUTPUT=results`) now works when a worker runs the node: it is resolved to an absolute path against the worker's working directory. Before, it failed the node with "Unsupported output location format", and it still does when the node runs without execution information.

## Upgrade notes

- The node never deletes results folders: one folder per execution accumulates under the results location. Operators manage that disk (for example with a periodic clean-up of old folders).
- Anything that reads the executed workflow from the results location by a fixed `<results location>/<file>.knwf` path must read the `destinationPath` output instead.

## Details

### continuum-feature-knime-executor

- New `node.KnimeExecutionFolders` (pure): the results location and the working folder of one execution. `KNIMEWorkflowExecutorNodeModel.execute` only delegates to it.
- Tests: `KnimeExecutionFoldersTest` (with and without execution information, escape refused, scheduled workflow id with `:`, `s3://` locations) and `KNIMEWorkflowExecutorNodeModelTest` (two executions write two files that both exist, working folders deleted on success and failure, the earlier location without execution information).
