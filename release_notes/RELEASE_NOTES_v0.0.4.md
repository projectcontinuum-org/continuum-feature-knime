# continuum-feature-knime v0.0.4

Built against `continuumPlatformVersion=0.0.23`.

## Highlights

- CONTNM-203: The repository moves to Java 25, Gradle 9.9.4 and Kotlin 2.4.21. The scheduler is built for Java 25 on Spring Boot 4.2.0 with jib 3.5.5 and the `eclipse-temurin:25-jre` base image; its Temporal BOM is 1.42.0 (was 1.28.0) and `protobuf-java` is inherited from the platform (4.36.2); CI sets up JDK 25 in `generic-module-builder.yml` and `on-release.yml`.
- CONTNM-203: The KNIME base image (`base-image/VERSION` is now `r-5.12.0-114-jre25-1`) carries a Temurin 25 JRE for the worker (the build check asserts `version "25.`); KNIME still starts with its own bundled JRE. The target-installer stage builds with `gradle:9.9-jdk25-noble` and Kotlin 2.4.21 and still produces Java 17 bytecode.
- Build cleanup: all Kotlin compiler warnings and Gradle deprecation warnings are eliminated. A new root `build.gradle.kts` declares the Kotlin plugins once (with `apply false`) so the Kotlin Gradle plugin is loaded by the root class loader and shared by every module, removing the "Kotlin plugin was loaded multiple times" warning and the duplicate Kotlin daemon sessions. The scheduler migrates from `RestTemplate` to `RestClient` (the `apiServerRestTemplate` bean is now `apiServerRestClient`); the executor's `URL(String)` calls are replaced with `URI.create(url).toURL()`. Test JVM flags (`--enable-native-access=ALL-UNNAMED`, `-XX:+EnableDynamicAgentLoading`, `-Xshare:off`) are added to silence JDK 25 notices from third-party libraries.

### Every execution of the KNIME Workflow Executor keeps its results in its own folder

The platform now gives every attempt of a node (first run, retry, loop iteration) its own execution folder and tells the node about it (`ExecutionContext.nodeExecution`, new in `continuum-commons` 0.0.23). The KNIME Workflow Executor uses it to keep the files of different executions apart:

- The executed `.knwf` is copied to `<results location>/<workflowId>/<nodeId>/<execution folder>/<file>.knwf` instead of `<results location>/<file>.knwf`, so two runs of the same workflow no longer overwrite each other's result; both copies stay. The `destinationPath` output names the new path. The results location is still `knime.results.output` / `KNIME_RESULTS_OUTPUT` (default `<tmpdir>/knime-results`).
- The temporary working folder is `<tmpdir>/knime_workspace_<execution folder>` and is still deleted after success and after failure.
- When the node runs without execution information (unit tests, or a worker on an older platform starter), it behaves as before: `<results location>/<file>.knwf` and `knime_workspace_<random uuid>`.
- A per-execution results folder that would resolve outside the results location fails the node without retry.
- A relative results location (for example `KNIME_RESULTS_OUTPUT=results`) now works when a worker runs the node: it is resolved to an absolute path against the worker's working directory. Before, it failed the node with "Unsupported output location format", and it still does when the node runs without execution information.

### The scheduler no longer pins protobuf-java

- CONTNM-216: `scheduler/build.gradle.kts` no longer sets `protobuf-java.version` to 3.25.8. The scheduler uses the platform's single protobuf-java line (4.36.2), like the worker.

## Upgrade notes

- CONTNM-216: Rebuild the scheduler image against platform 0.0.23: it now carries protobuf-java 4.36.2 instead of 3.25.8. Do not add a protobuf pin in this repository. Not verified with a real KNIME run or the KNIME base image.

- CONTNM-203: Platform 0.0.23 needs JDK 25 and Gradle 9.x; a build still on Gradle 8.14 / JDK 21 must stay on platform 0.0.22 or earlier. Migration checklist: JDK 25, Gradle 9.x wrapper, Kotlin 2.4.21, base image `eclipse-temurin:25-jre`, `setup-java` 25 in CI, `continuumPlatformVersion` 0.0.23.
- CONTNM-203: Publish the base image `r-5.12.0-114-jre25-1` (`build-base-image.yml`) before releasing the worker image, and run a KNIME node on the new worker to confirm the Java 25 worker JRE works next to KNIME's own JRE.

- Built against a `continuum-commons` where a workflow has no `id` and carries a required format `version`. The KNIME schedule workflow the scheduler sends to the api-server is stamped `version: 1` and has no `id`. Schedules created before this change hold a workflow without `version` (and a node id that is a UUID) and cannot be used any more: delete them (or clear the api-server's schedules) and create them again.
- The node never deletes results folders: one folder per execution accumulates under the results location. Operators manage that disk (for example with a periodic clean-up of old folders).
- Anything that reads the executed workflow from the results location by a fixed `<results location>/<file>.knwf` path must read the `destinationPath` output instead.

## Details

### continuum-feature-knime-executor

- The executor no longer declares a direct `com.fasterxml.jackson.module:jackson-module-kotlin` dependency. Its source uses Jackson 3 (`tools.jackson`), and Jackson 2 already reaches it transitively through the platform worker starter and the Temporal SDK, so the pin was unnecessary. It is removed from `features/continuum-feature-knime-executor/build.gradle.kts`.
- New `node.KnimeExecutionFolders` (pure): the results location and the working folder of one execution. `KNIMEWorkflowExecutorNodeModel.execute` only delegates to it.
- Tests: `KnimeExecutionFoldersTest` (with and without execution information, escape refused, scheduled workflow id with `:`, `s3://` locations) and `KNIMEWorkflowExecutorNodeModelTest` (two executions write two files that both exist, working folders deleted on success and failure, the earlier location without execution information).

### scheduler

- `KnimeScheduleWorkflowMapper.toWorkflowModel` builds the single-node schedule workflow with `version = WORKFLOW_SUPPORTED_VERSION_MAX` (the newest workflow format version `continuum-commons` supports, currently 1) and no `id`; the api-server assigns the schedule and run ids itself. Test: `KnimeScheduleWorkflowMapperTest` checks the version and that the serialized workflow has no `id`.
- The schedule workflow's single node now has the fixed id `knime_executor` instead of the KNIME workflow's UUID. A node id must match `^[A-Za-z0-9_]{1,64}$` (api-server rule since platform 0.0.23, also enforced by the worker), and a UUID contains dashes, so creating a KNIME schedule was rejected as an invalid workflow. The KNIME workflow is identified by the content URL in the node's `workflowLocation`, which is what the scheduler already reads (`extractKnimeWorkflowId`); nothing read the node id. `toWorkflowModel` no longer takes the (now unused) `knimeWorkflowId`. The executor's results folder uses the node id, so a scheduled run now writes to `<results location>/<workflowId>/knime_executor/<execution folder>/`. Test: `KnimeScheduleWorkflowMapperTest` checks the id with the platform's `NodeIdRule` and that the KNIME workflow id is still read from the content URL.

### Build cleanup (build warnings eliminated)

- New root `build.gradle.kts` declares `kotlin("jvm")`, `kotlin("plugin.spring")` and `kotlin("plugin.jpa")` with `apply false`, so the Kotlin Gradle plugin loads once at the root class loader instead of once per module. The Kotlin plugin version lines are removed from `settings.gradle.kts` `pluginManagement.plugins`; the `val continuumPlatformVersion: String by settings` deprecation is replaced with `providers.gradleProperty("continuumPlatformVersion").get()`. Together these remove the "Kotlin plugin was loaded multiple times" warning, the "Detected multiple Kotlin daemon sessions" message, and the `by settings` Gradle deprecation.
- The four `val name by tasks.registering(Type::class) { }` delegated-property declarations in `scheduler/build.gradle.kts` are replaced with the `val name = tasks.register<Type>("name") { }` form (the Gradle 9-recommended syntax), removing four `by registering` deprecation warnings.
- The scheduler's `apiServerRestTemplate` bean (class `ApiServerRestTemplateConfig`) is replaced by `apiServerRestClient` (class `ApiServerRestClientConfig`) using `RestClient`. `CredentialsApiClient` and `WorkflowScheduleApiClient` use the fluent `RestClient` API instead of `RestTemplate.exchange()`. Behaviour is unchanged: same URLs, `x-continuum-user-id` header, 30 s connect/read timeouts, and error handling (400 -> `KnimeWorkflowScheduleRequestInvalidException`, 404 -> `null` or `KnimeWorkflowScheduleNotFoundException`). The scheduler tests mock the API clients directly, so no test changes were needed.
- The executor's two `java.net.URL(String)` constructor calls (in `KNIMEWorkflowExecutorNodeModel.downloadFromHttp` and `uploadExecutionResult`) are replaced with `URI.create(url).toURL()`, the JDK 25-recommended replacement.
- Two redundant `!!` assertions on `NodeRuntimeException.message` (non-null) in `KNIMEWorkflowExecutorNodeModelTest` are removed.
- Test JVM flags (`--enable-native-access=ALL-UNNAMED`, `-XX:+EnableDynamicAgentLoading`, `-Xshare:off`) are added to the root `build.gradle.kts` `allprojects` block, covering every module including the scheduler (which applies Kotlin directly but is still a subproject of the root `allprojects` block), silencing JDK 25 CDS and Mockito/ByteBuddy notices.
