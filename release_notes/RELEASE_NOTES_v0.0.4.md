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

- Built against a `continuum-commons` where a workflow has no `id` and carries a required format `version`. The KNIME schedule workflow the scheduler sends to the api-server is stamped `version: 1` and has no `id`. Schedules created before this change hold a workflow without `version` (and a node id that is a UUID) and cannot be used any more: delete them (or clear the api-server's schedules) and create them again.
- The node never deletes results folders: one folder per execution accumulates under the results location. Operators manage that disk (for example with a periodic clean-up of old folders).
- Anything that reads the executed workflow from the results location by a fixed `<results location>/<file>.knwf` path must read the `destinationPath` output instead.

## Details

### continuum-feature-knime-executor

- New `node.KnimeExecutionFolders` (pure): the results location and the working folder of one execution. `KNIMEWorkflowExecutorNodeModel.execute` only delegates to it.
- Tests: `KnimeExecutionFoldersTest` (with and without execution information, escape refused, scheduled workflow id with `:`, `s3://` locations) and `KNIMEWorkflowExecutorNodeModelTest` (two executions write two files that both exist, working folders deleted on success and failure, the earlier location without execution information).

### scheduler

- `KnimeScheduleWorkflowMapper.toWorkflowModel` builds the single-node schedule workflow with `version = WORKFLOW_SUPPORTED_VERSION_MAX` (the newest workflow format version `continuum-commons` supports, currently 1) and no `id`; the api-server assigns the schedule and run ids itself. Test: `KnimeScheduleWorkflowMapperTest` checks the version and that the serialized workflow has no `id`.
- The schedule workflow's single node now has the fixed id `knime_executor` instead of the KNIME workflow's UUID. A node id must match `^[A-Za-z0-9_]{1,64}$` (api-server rule since platform 0.0.23, also enforced by the worker), and a UUID contains dashes, so creating a KNIME schedule was rejected as an invalid workflow. The KNIME workflow is identified by the content URL in the node's `workflowLocation`, which is what the scheduler already reads (`extractKnimeWorkflowId`); nothing read the node id. `toWorkflowModel` no longer takes the (now unused) `knimeWorkflowId`. The executor's results folder uses the node id, so a scheduled run now writes to `<results location>/<workflowId>/knime_executor/<execution folder>/`. Test: `KnimeScheduleWorkflowMapperTest` checks the id with the platform's `NodeIdRule` and that the KNIME workflow id is still read from the content URL.
