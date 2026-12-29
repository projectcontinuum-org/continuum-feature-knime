pluginManagement {
    val continuumPlatformVersion = providers.gradleProperty("continuumPlatformVersion").get()
    repositories {
        mavenLocal()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("org.projectcontinuum.feature") version continuumPlatformVersion
        id("org.projectcontinuum.feature-java") version continuumPlatformVersion
        id("org.projectcontinuum.worker") version continuumPlatformVersion
    }
}

rootProject.name = "continuum-feature-knime"

include(":features:continuum-feature-knime-executor")
include(":worker")
include(":scheduler")
