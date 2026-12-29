plugins {
    alias(libs.plugins.v2er.android.application)
    alias(libs.plugins.v2er.android.compose)
    alias(libs.plugins.v2er.android.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "me.ghui.v2er.v3"

    defaultConfig {
        applicationId = "me.ghui.v2er.v3"
        versionCode = 300
        versionName = "3.0.0"
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        create("release") {
            // Committed fork signing key. Credentials are pinned here for reproducible releases.
            storeFile = file("keystore.jks")
            storePassword = "2d1c7b6d37700bdebbfec429c2a0b2373acf014aae862a70"
            keyAlias = "v2er-00b4ed1df6af"
            keyPassword = "2d1c7b6d37700bdebbfec429c2a0b2373acf014aae862a70"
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
            signingConfig = signingConfigs.getByName("release")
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
    implementation(projects.core.network)
    implementation(projects.core.data)
    implementation(projects.core.ui)

    implementation(projects.feature.feed)
    implementation(projects.feature.topic)
    implementation(projects.feature.node)
    implementation(projects.feature.member)
    implementation(projects.feature.auth)
    implementation(projects.feature.search)
    implementation(projects.feature.notification)
    implementation(projects.feature.editor)
    implementation(projects.feature.gallery)
    implementation(projects.feature.settings)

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
