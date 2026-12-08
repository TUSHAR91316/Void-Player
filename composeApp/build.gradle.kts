
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    jvmToolchain(21)

    androidTarget()
    jvm("desktop")


    sourceSets {
        val commonMain by getting {
            dependencies {
                implementation(compose.runtime)
                implementation(compose.foundation)
                implementation(compose.material3) // Using Material 3!
                implementation(compose.materialIconsExtended) // For professional media icons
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

android {
    namespace = "com.tushar.voidplayer"
    compileSdk = 36 // Android 16 (Baklava)

    buildFeatures {
        buildConfig = true
    }

    val appId = (project.findProperty("VOID_APPLICATION_ID") as? String)
        ?: System.getenv("VOID_APPLICATION_ID")
        ?: "com.tushar.voidplayer"
    val distribution = (project.findProperty("VOID_DISTRIBUTION") as? String)
        ?: System.getenv("VOID_DISTRIBUTION")
        ?: (if (appId == "com.orbitwork.VoidPlayer") "full" else "fdroid")

    defaultConfig {
        // Published package on F-Droid and GitHub Releases. Changing it breaks updates for
        // every installed user: F-Droid rejects a build whose package differs from its app ID.
        // Google Play builds can be generated locally using -PVOID_APPLICATION_ID=com.orbitwork.VoidPlayer.
        applicationId = appId
        minSdk = 26
        targetSdk = 36 // Android 16
        versionCode = 10
        versionName = "2.6.0-pre"

        buildConfigField("String", "DISTRIBUTION", "\"$distribution\"")
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    
    val localProps = Properties()
    val localPropsFile = rootProject.file("local.properties")
    if (localPropsFile.exists()) {
        localPropsFile.inputStream().use { localProps.load(it) }
    }

    signingConfigs {
        create("release") {
            val envFile: String? = System.getenv("VOID_KEYSTORE_FILE")
            val propFile = project.findProperty("VOID_KEYSTORE_FILE") as? String
            val localFile: String? = localProps.getProperty("VOID_KEYSTORE_FILE")
            val keystorePath = envFile ?: propFile ?: localFile ?: "keystore.jks"
            val keystoreFile = rootProject.file(keystorePath)

            val envPass: String? = System.getenv("VOID_KEYSTORE_PASSWORD")
            val propPass = project.findProperty("VOID_KEYSTORE_PASSWORD") as? String
            val localPass: String? = localProps.getProperty("VOID_KEYSTORE_PASSWORD")
            val keystorePass = envPass ?: propPass ?: localPass

            val envAlias: String? = System.getenv("VOID_KEY_ALIAS")
            val propAlias = project.findProperty("VOID_KEY_ALIAS") as? String
            val localAlias: String? = localProps.getProperty("VOID_KEY_ALIAS")
            val keyAliasName = envAlias ?: propAlias ?: localAlias ?: "voidplayer"

            val envKeyPass: String? = System.getenv("VOID_KEY_PASSWORD")
            val propKeyPass = project.findProperty("VOID_KEY_PASSWORD") as? String
            val localKeyPass: String? = localProps.getProperty("VOID_KEY_PASSWORD")
            val keyPass = envKeyPass ?: propKeyPass ?: localKeyPass ?: keystorePass

            if (keystoreFile.exists() && !keystorePass.isNullOrBlank()) {
                storeFile = keystoreFile
                storePassword = keystorePass
                keyAlias = keyAliasName
                keyPassword = keyPass
            }
        }
    }
    
    buildTypes {
        getByName("release") {
            vcsInfo.include = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val releaseSigning = signingConfigs.findByName("release")
            if (releaseSigning?.storeFile != null && releaseSigning.storeFile!!.exists()) {
                signingConfig = releaseSigning
            }
        }
    }

    packaging {
        resources {
            excludes += "META-INF/version-control-info.textproto"
        }
    }

    applicationVariants.all {
        val variant = this
        outputs.all {
            val outputImpl = this as? com.android.build.gradle.internal.api.ApkVariantOutputImpl
            if (outputImpl != null) {
                val versionName = defaultConfig.versionName
                // Release output is named exactly like the asset fdroiddata's `Binaries:` URL
                // expects (V%v/VoidPlayer-%v-release.apk), so it can be uploaded as is.
                outputImpl.outputFileName = "VoidPlayer-${versionName}-${variant.buildType.name}.apk"
            }
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    dependencies {
        debugImplementation(libs.compose.ui.tooling)
    }
}

// Convenience task aliases for backward compatibility with previous CI scripts and docs.
tasks.register("assembleFdroidRelease") {
    dependsOn("assembleRelease")
}
tasks.register("assembleFdroidDebug") {
    dependsOn("assembleDebug")
}
tasks.register("assembleFullRelease") {
    dependsOn("assembleRelease")
}
tasks.register("assembleFullDebug") {
    dependsOn("assembleDebug")
}
tasks.register("testFdroidDebugUnitTest") {
    dependsOn("testDebugUnitTest")
}

compose.desktop {
    application {
        mainClass = "com.tushar.voidplayer.desktop.MainKt"
        nativeDistributions {
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Deb,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.AppImage
            )
            packageName = "void-player"
            packageVersion = "2.6.0"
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


