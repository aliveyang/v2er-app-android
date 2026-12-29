plugins {
    alias(libs.plugins.v2er.android.feature)
}

android {
    namespace = "me.ghui.v2er.v3.feature.editor"
}

dependencies {
    implementation(libs.androidx.activity.compose)
}
