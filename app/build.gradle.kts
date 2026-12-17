import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "com.liteschedule.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.liteschedule.app"
        minSdk = 23
        targetSdk = 34
        versionCode = 15
        versionName = "3.0.10"
    }

    signingConfigs {
        create("release") {
            val envStorePath = System.getenv("SIGNING_KEYSTORE_PATH")
            val storeFilePath = if (!envStorePath.isNullOrBlank()) {
                envStorePath
            } else {
                keystoreProps.getProperty("storeFile")
            }

            if (!storeFilePath.isNullOrBlank()) {
                val rawFile = File(storeFilePath)
                storeFile = if (rawFile.isAbsolute) rawFile else rootProject.file(storeFilePath)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                    ?: keystoreProps.getProperty("storePassword")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                    ?: keystoreProps.getProperty("keyAlias")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
                    ?: keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
