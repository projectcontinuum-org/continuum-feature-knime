plugins {
  // Declared once here (version from pluginManagement in settings.gradle.kts) so the Kotlin Gradle plugin is
  // loaded by the root project's class loader and shared by every module instead of once per module. Without this
  // root declaration, Gradle loads the Kotlin plugin separately for the scheduler (which applies it directly) and
  // for the worker/executor (which get it through the convention plugin), producing the "Kotlin plugin was loaded
  // multiple times" warning and spinning up multiple Kotlin daemon sessions.
  kotlin("jvm") version "2.4.21" apply false
  kotlin("plugin.spring") version "2.4.21" apply false
  kotlin("plugin.jpa") version "2.4.21" apply false
}

// JVM flags for every test JVM in the repo, set once here so no module repeats them. They silence JDK 25 notices
// that come from third-party libraries and cannot be fixed in this repository. The `allprojects` block below
// covers every subproject, including the scheduler (which applies Kotlin directly rather than through the
// convention plugin), so the scheduler no longer needs its own copy of these flags.
// The flag list mirrors continuum-platform-core/build.gradle.kts (root testJvmFlags).
val testJvmFlags = listOf(
  // snappy-java loads its native library through System::load, which JDK 25 reports as a restricted method.
  "--enable-native-access=ALL-UNNAMED",
  // Mockito (ByteBuddy) attaches an agent to the running JVM; JDK 25 warns about dynamic agent loading unless allowed.
  "-XX:+EnableDynamicAgentLoading",
  // With the Mockito agent appended to the boot classpath, class-data sharing prints "Sharing is only supported for boot
  // loader classes"; turning sharing off removes the notice.
  "-Xshare:off",
)

allprojects {
  tasks.withType<Test>().configureEach {
    jvmArgs(testJvmFlags)
  }
}
