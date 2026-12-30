plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    jvmToolchain(21)

    android {
        namespace = "com.tushar.voidplayer.shared"
        compileSdk = 37
        minSdk = 26

        withHostTestBuilder {}.configure {}
        androidResources {
            enable = true
        }
    }

    jvm("desktop")

    sourceSets {
        val commonMain by getting {
            dependencies {
                implementation(compose.runtime)
                implementation(compose.foundation)
                implementation(compose.material3)
                implementation(compose.materialIconsExtended)
                implementation(compose.ui)
                implementation(compose.components.resources)
                implementation(libs.compose.ui.tooling.preview)
            }
        }
        val commonTest by getting {
            dependencies {
                implementation(kotlin("test"))
            }
        }
        val jvmShared by creating {
            dependsOn(commonMain)
            dependencies {
                implementation(libs.jaudiotagger)
            }
        }
        val androidMain by getting {
            dependsOn(jvmShared)
            dependencies {
                implementation(libs.androidx.activity.compose)
                implementation(libs.documentfile)
                implementation(libs.media3.exoplayer)
                implementation(libs.media3.session)
                implementation(libs.media3.ui)
                implementation(libs.androidx.palette)
            }
        }
        val desktopMain by getting {
            dependsOn(jvmShared)
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.vlcj)
                implementation(libs.sqlite.jdbc)
                implementation(libs.dbus.java.core)
                implementation(libs.dbus.java.transport.unixsocket)
                implementation(libs.json)
                implementation(libs.kotlinx.coroutines.swing)
            }
        }
        val desktopTest by getting {
            dependencies {
                implementation(kotlin("test"))
            }
        }
    }
}

// The only place that holds the Linux app version. DesktopBuildInfo reads it at run time.
val linuxVersion = "2.8.1"

compose.desktop {
    application {
        mainClass = "com.tushar.voidplayer.desktop.MainKt"
        jvmArgs("-Dvoidplayer.version=$linuxVersion")
        nativeDistributions {
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Deb,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.AppImage
            )
            // From the suggestRuntimeModules task. Without them the packaged app closes at start.
            modules("java.instrument", "java.sql", "jdk.security.auth", "jdk.unsupported")
            packageName = "void-player"
            packageVersion = linuxVersion
            description = "Void Player - Hi-Fi Audio Experience"
            vendor = "Byte-Labs"
            linux {
                packageName = "void-player"
                menuGroup = "AudioVideo"
                appCategory = "AudioVideo"
            }
        }
    }
}
