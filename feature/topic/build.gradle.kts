plugins {
    alias(libs.plugins.v2er.android.feature)
}

android {
    namespace = "me.ghui.v2er.v3.feature.topic"
}

dependencies {
    implementation(libs.androidx.activity.compose)
}
