plugins {
    alias(libs.plugins.v2er.android.feature)
}

android {
    namespace = "me.ghui.v2er.v3.feature.gallery"
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.coil.compose)
}
