import java.util.Properties

plugins {
    alias(libs.plugins.v2er.android.application)
    alias(libs.plugins.v2er.android.compose)
    alias(libs.plugins.v2er.android.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "me.ghui.v2er.v3"

    defaultConfig {
        applicationId = "me.ghui.v2er.v4"
        versionCode = 401
        versionName = "4.0.1"
    }

    buildFeatures {
        buildConfig = true
    }

    val localProps = Properties().apply {
        val localPropsFile = rootProject.file("local.properties")
        if (localPropsFile.isFile) {
            localPropsFile.inputStream().use(::load)
        }
    }

    fun signingValue(envKey: String, propKey: String): String? =
        System.getenv(envKey)?.takeIf { it.isNotBlank() }
            ?: localProps.getProperty(propKey)?.takeIf { it.isNotBlank() }

    val releaseStorePath = signingValue("KEYSTORE_PATH", "keystore.path")
    val releaseStorePassword = signingValue("KEYSTORE_STORE_PASSWORD", "keystore.storePassword")
    val releaseKeyAlias = signingValue("KEYSTORE_KEY_ALIAS", "keystore.keyAlias")
    val releaseKeyPassword = signingValue("KEYSTORE_KEY_PASSWORD", "keystore.keyPassword")
    val releaseStoreFile = releaseStorePath?.let(rootProject::file)
    val hasReleaseSigning = releaseStoreFile?.isFile == true &&
        releaseStorePassword != null &&
        releaseKeyAlias != null &&
        releaseKeyPassword != null

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    } else {
        logger.warn("Release signing config is not fully configured; release builds will remain unsigned.")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("release") else null
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(projects.core.model)
    implementation(projects.core.forumApi)
    implementation(projects.core.content)
    implementation(projects.core.network)
    implementation(projects.core.data)
    implementation(projects.core.ui)

    implementation(projects.feature.gallery)
    implementation(projects.feature.settings)
    implementation(projects.feature.forum)

    implementation(projects.site.v2ex)
    implementation(projects.site.linuxdo)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.gif)

    testImplementation(libs.junit4)
}
