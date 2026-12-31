plugins {
    alias(libs.plugins.v2er.android.library)
    alias(libs.plugins.v2er.android.hilt)
}

android {
    namespace = "me.ghui.v2er.v4.site.v2ex"
}

dependencies {
    api(projects.core.forumApi)
    implementation(projects.core.network)
    implementation(projects.core.content)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
