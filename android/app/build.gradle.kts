import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 签名材料放在仓库外：环境变量 BILI_SAVER_SIGNING_PROPERTIES 指向 keystore.properties，
// 或 %LOCALAPPDATA%/bili-saver/keystore.properties；缺签名时 release 直接失败（不回退 debug）。
val signingPropertiesPath: String? = System.getenv("BILI_SAVER_SIGNING_PROPERTIES")?.takeIf { it.isNotBlank() }
    ?: System.getenv("LOCALAPPDATA")?.let { File(it, "bili-saver/keystore.properties").absolutePath }
val ks = Properties()
val ksFile = signingPropertiesPath?.let { File(it) }
if (ksFile != null && ksFile.isFile) {
    FileInputStream(ksFile).use { ks.load(InputStreamReader(it, "UTF-8")) }
}
val requiredKeys = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
val hasSigningProperties = requiredKeys.all { !ks.getProperty(it).isNullOrBlank() }
val releaseStoreFile = if (hasSigningProperties) rootProject.file(ks.getProperty("storeFile")) else null
val releaseSigningReady = hasSigningProperties && releaseStoreFile != null && releaseStoreFile.isFile

gradle.taskGraph.whenReady {
    val packagesRelease = allTasks.any { t ->
        val name = t.name.lowercase()
        name.contains("release") &&
            (name.startsWith("assemble") || name.startsWith("package") || name.startsWith("bundle"))
    }
    if (packagesRelease && !releaseSigningReady) {
        throw GradleException(
            "Release builds require valid signing properties. Set BILI_SAVER_SIGNING_PROPERTIES " +
                "or create %LOCALAPPDATA%/bili-saver/keystore.properties. Debug fallback is disabled."
        )
    }
}

android {
    namespace = "com.evilflower.bilisave"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.evilflower.bilisave"
        minSdk = 24
        targetSdk = 34
        versionCode = 120
        versionName = "1.5.5"
        vectorDrawables { useSupportLibrary = true }
    }

    if (releaseSigningReady) {
        signingConfigs {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = ks.getProperty("storePassword")
                keyAlias = ks.getProperty("keyAlias")
                keyPassword = ks.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
        }
        getByName("release") {
            isMinifyEnabled = false
            if (releaseSigningReady) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("io.github.kyant0:backdrop:2.0.2")
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")
    implementation("com.google.zxing:core:3.5.3")
}
