import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/**
 * Release signing comes from environment variables (CI) or an untracked `keystore.properties`
 * at the repository root (local builds). Without either, `assembleRelease` yields an unsigned APK.
 */
val releaseSigning: Map<String, String>? = run {
    val props = Properties()
    rootProject.file("keystore.properties").takeIf { it.isFile }?.inputStream()?.use(props::load)
    fun value(env: String, prop: String): String? =
        System.getenv(env)?.takeIf { it.isNotBlank() } ?: props.getProperty(prop)?.takeIf { it.isNotBlank() }

    val storeFile = value("CELLDECK_KEYSTORE_FILE", "storeFile") ?: return@run null
    mapOf(
        "storeFile" to storeFile,
        "storePassword" to (value("CELLDECK_KEYSTORE_PASSWORD", "storePassword") ?: return@run null),
        "keyAlias" to (value("CELLDECK_KEY_ALIAS", "keyAlias") ?: return@run null),
        "keyPassword" to (value("CELLDECK_KEY_PASSWORD", "keyPassword") ?: return@run null),
    )
}

android {
    namespace = "dev.mattdev0.celldeck"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "dev.mattdev0.celldeck"
        minSdk = 26
        // API 37 adds local-network access rules for LAN traffic; stay on 36 until that is handled.
        targetSdk = 36
        versionCode = providers.gradleProperty("celldeck.versionCode").get().toInt()
        versionName = providers.gradleProperty("celldeck.versionName").get()
    }

    signingConfigs {
        if (releaseSigning != null) {
            create("release") {
                storeFile = rootProject.file(releaseSigning.getValue("storeFile"))
                storePassword = releaseSigning.getValue("storePassword")
                keyAlias = releaseSigning.getValue("keyAlias")
                keyPassword = releaseSigning.getValue("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
    }

    lint {
        warningsAsErrors = false
        abortOnError = true
        // targetSdk is pinned deliberately (see defaultConfig).
        disable += "OldTargetApi"
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":shared"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.zxing.core)

    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
}
