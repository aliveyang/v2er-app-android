plugins {
    alias(libs.plugins.v2er.android.library)
    alias(libs.plugins.v2er.android.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "me.ghui.v2er.v3.core.data"
}

dependencies {
    api(projects.core.model)
    api(projects.core.forumApi)
    implementation(projects.core.network)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)

    testImplementation(libs.okhttp.mockwebserver)
}
