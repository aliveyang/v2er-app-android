plugins {
    alias(libs.plugins.v2er.android.library)
    alias(libs.plugins.v2er.android.compose)
}

android {
    namespace = "me.ghui.v2er.v3.core.ui"
}

dependencies {
    api(projects.core.model)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.webkit)
    implementation(libs.jsoup)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.gif)
}
