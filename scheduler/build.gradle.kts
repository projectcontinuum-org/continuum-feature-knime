import com.github.gradle.node.npm.task.NpmTask

plugins {
    kotlin("jvm")
    kotlin("plugin.spring")
    kotlin("plugin.jpa")
    id("org.springframework.boot") version "4.2.0"
    id("io.spring.dependency-management") version "1.1.7"
    id("com.google.cloud.tools.jib") version "3.5.5"
    id("com.github.node-gradle.node") version "3.2.1"
}

group = "org.projectcontinuum.core"
description = "Continuum KNIME Scheduler — object-store CRUD proxy for KNIME workflow (.knwf) files"
version = property("featureVersion").toString()

val continuumPlatformVersion = property("continuumPlatformVersion").toString()

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    // Canonical ContinuumWorkflowModel — required so composing/deserializing the workflow
    // model here uses the exact same schema api-server validates against.
    implementation("org.projectcontinuum.core:continuum-commons:$continuumPlatformVersion")

    implementation("org.springframework.boot:spring-boot-starter")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-validation")

    // Swagger-UI
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:2.8.6")

    // PostgreSQL / JPA bookkeeping
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-json")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.postgresql:postgresql")

    // AWS S3 (minio + aws-s3 backends)
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:sts")

    // Test dependencies
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testImplementation("org.mockito.kotlin:mockito-kotlin:5.3.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

dependencyManagement {
    imports {
        mavenBom("io.temporal:temporal-bom:1.42.0")
        mavenBom("software.amazon.awssdk:bom:2.30.7")
    }
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict", "-java-parameters")
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
    // The test-JVM flags (native access, dynamic agent, class-data sharing) are applied once by the root
    // build.gradle.kts through its `allprojects { tasks.withType<Test>().configureEach { jvmArgs(...) } }` block,
    // which covers every subproject including the scheduler. No flags are repeated here so they live in one place.
}

jib {
    from {
        image = "eclipse-temurin:25-jre"
    }

    to {
        image = "docker.io/projectcontinuum/continuum-knime-scheduler:${project.version}"
        auth {
            username = System.getenv("DOCKER_REPO_USERNAME") ?: ""
            password = System.getenv("DOCKER_REPO_PASSWORD") ?: ""
        }
    }
}

// ============================================================================
// Frontend build tasks (uses node-gradle plugin to auto-download Node.js)
// ============================================================================
node {
    version.set("22.12.0")
    download.set(true)
    nodeProjectDir.set(file("frontend"))
}

val frontendDist = file("frontend/dist")

val frontendInstall = tasks.register<NpmTask>("frontendInstall") {
    description = "Install frontend npm dependencies"
    group = "frontend"
    args.set(listOf("install"))
    inputs.file(file("frontend/package.json"))
    inputs.files(file("frontend/package-lock.json")).optional()
    outputs.dir(file("frontend/node_modules"))
}

val frontendBuild = tasks.register<NpmTask>("frontendBuild") {
    description = "Build the frontend (Vite + React)"
    group = "frontend"
    dependsOn(frontendInstall)
    args.set(listOf("run", "build"))
    inputs.dir(file("frontend/src"))
    inputs.file(file("frontend/index.html"))
    inputs.file(file("frontend/vite.config.ts"))
    inputs.file(file("frontend/tsconfig.json"))
    inputs.file(file("frontend/tailwind.config.js"))
    inputs.file(file("frontend/postcss.config.js"))
    outputs.dir(frontendDist)
}

val copyFrontend = tasks.register<Copy>("copyFrontend") {
    description = "Copy built frontend into Spring Boot static resources"
    group = "frontend"
    dependsOn(frontendBuild)
    from(frontendDist)
    into(layout.buildDirectory.dir("resources/main/static"))
}

tasks.named("processResources") {
    dependsOn(copyFrontend)
}

val frontendClean = tasks.register<Delete>("frontendClean") {
    description = "Clean frontend build output"
    group = "frontend"
    delete(frontendDist)
}

tasks.named("clean") {
    dependsOn(frontendClean)
}
