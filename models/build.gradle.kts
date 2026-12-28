import com.google.devtools.ksp.gradle.KspAATask
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

plugins {
    alias(libs.plugins.multiplatform)
    alias(libs.plugins.serialization)
    alias(libs.plugins.dokka)
    alias(libs.plugins.mavenPublish)
    alias(libs.plugins.ksp)
    alias(libs.plugins.poko)
}

dependencies {
    add("kspCommonMainMetadata", project(":codegen"))
}

kotlin {
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation()

    jvmToolchain(libs.versions.jvmToolchain.get().toInt())
    jvm()
    js {
        browser()
        nodejs()
    }
    macosArm64()
    mingwX64()
    linuxX64()
    linuxArm64()

    iosX64()
    iosArm64()
    iosSimulatorArm64()
    tvosArm64()
    tvosSimulatorArm64()
    watchosArm64()
    watchosSimulatorArm64()

    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain {
            kotlin.srcDir("build/generated/ksp/metadata/commonMain/kotlin")
            dependencies {
                implementation(libs.serialization.core)
                implementation(libs.serialization.json)
            }
        }

        commonTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }

        jvmTest {
            dependencies {
                implementation(kotlin("test-junit"))
            }
        }
    }
}

// The generated code is part of the common sources, so everything that reads them has to wait for it
val generateCommonCode = "kspCommonMainKotlinMetadata"
tasks.withType<KotlinCompilationTask<*>>().configureEach { dependsOn(generateCommonCode) }
tasks.withType<KspAATask>().configureEach {
    if (name != generateCommonCode) dependsOn(generateCommonCode)
}
tasks.withType<AbstractArchiveTask>().configureEach {
    if (name.endsWith("SourcesJar", ignoreCase = true)) dependsOn(generateCommonCode)
}
