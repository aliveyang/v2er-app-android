plugins {
    alias(libs.plugins.v2er.android.library)
    alias(libs.plugins.v2er.android.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "me.ghui.v2er.v3.core.network"
}

dependencies {
    api(projects.core.model)
    api(projects.core.forumApi)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.webkit)
    implementation(libs.okhttp)
    implementation(libs.okhttp.dnsoverhttps)
    implementation(libs.okhttp.logging)
    implementation(libs.jsoup)

    testImplementation(libs.okhttp.mockwebserver)
}
