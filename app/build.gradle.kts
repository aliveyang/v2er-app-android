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
        versionCode = 400
        versionName = "4.0.0"
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        create("release") {
            // Committed fork signing key. Credentials are pinned here for reproducible releases.
            storeFile = file("keystore-v4.jks")
            storePassword = "dd71886ffc7761802f7da6e2a0e340c6ac1a67d6793bc12e"
            keyAlias = "v2er-v4-release"
            keyPassword = "dd71886ffc7761802f7da6e2a0e340c6ac1a67d6793bc12e"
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
