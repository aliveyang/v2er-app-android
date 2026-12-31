plugins {
    alias(libs.plugins.v2er.android.library)
    alias(libs.plugins.v2er.android.compose)
}

android {
    namespace = "me.ghui.v2er.v4.core.content"
}

dependencies {
    api(projects.core.forumApi)

    implementation(libs.jsoup)
    implementation(libs.coil.compose)

    testImplementation(libs.junit4)
}
