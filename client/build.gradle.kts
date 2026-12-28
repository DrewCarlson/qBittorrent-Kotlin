plugins {
    alias(libs.plugins.multiplatform)
    alias(libs.plugins.serialization)
    alias(libs.plugins.dokka)
    alias(libs.plugins.mavenPublish)
}

kotlin {
    jvmToolchain(libs.versions.jvmToolchain.get().toInt())
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation()

    jvm()
    js {
        browser {
            testTask {
                useMocha {
                    timeout = "10000"
                }
            }
        }
        nodejs {
            testTask {
                useMocha {
                    timeout = "10000"
                }
            }
        }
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
            dependencies {
                api(project(":qbittorrent-models"))
                implementation(libs.coroutines.core)
                implementation(libs.serialization.json)
                implementation(libs.ktor.client.core)
                implementation(libs.ktor.client.contentNegotiation)
                implementation(libs.ktor.serialization)
            }
        }
        commonTest {
            dependencies {
                implementation(libs.ktor.client.logging)
                implementation(libs.ktor.client.mock)
                implementation(libs.coroutines.test)
                implementation(libs.coroutines.turbine)
                implementation(kotlin("test"))
            }
        }

        jvmTest {
            dependencies {
                implementation(libs.ktor.client.cio)
                implementation(kotlin("test-junit"))
            }
        }

        jsTest {
            dependencies {
                implementation(libs.ktor.client.js)
            }
        }

        appleTest {
            dependencies {
                implementation(libs.ktor.client.darwin)
            }
        }

        mingwTest {
            dependencies {
                implementation(libs.ktor.client.winhttp)
            }
        }
        linuxTest {
            dependencies {
                implementation(libs.ktor.client.curl)
            }
        }
    }
}

// QBittorrentClientTests need a qBittorrent server at localhost:9090, enable them with -PserverTests=true
val serverTests = providers.gradleProperty("serverTests").map(String::toBoolean).getOrElse(false)
tasks.withType<AbstractTestTask>().configureEach {
    if (!serverTests) {
        filter.excludeTestsMatching("qbittorrent.QBittorrentClientTests.*")
    }
}
