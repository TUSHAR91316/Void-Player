import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.tushar.voidplayer"
    compileSdk = 37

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
        applicationId = appId
        minSdk = 26
        targetSdk = 36
        versionCode = 10
        versionName = "2.6.0"

        manifestPlaceholders["VOID_DISTRIBUTION"] = distribution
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

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

androidComponents {
    onVariants { variant ->
        val buildTypeName = variant.buildType ?: "release"
        val versionName = android.defaultConfig.versionName ?: "2.6.0-pre"
        variant.outputs.forEach { output ->
            if (output is com.android.build.api.variant.impl.VariantOutputImpl) {
                output.outputFileName.set("VoidPlayer-${versionName}-${buildTypeName}.apk")
            }
        }
    }
}

dependencies {
    implementation(project(":composeApp"))
    debugImplementation(libs.compose.ui.tooling)
}

// Convenience task aliases for backward compatibility with CI scripts and docs.
tasks.register("assembleFdroidRelease") { dependsOn("assembleRelease") }
tasks.register("assembleFdroidDebug") { dependsOn("assembleDebug") }
tasks.register("assembleFullRelease") { dependsOn("assembleRelease") }
tasks.register("assembleFullDebug") { dependsOn("assembleDebug") }
