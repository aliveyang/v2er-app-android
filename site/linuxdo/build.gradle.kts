plugins {
    alias(libs.plugins.v2er.android.library)
    alias(libs.plugins.v2er.android.hilt)
}

android {
    namespace = "me.ghui.v2er.v4.site.linuxdo"
}

dependencies {
    implementation(projects.engine.discourse)
    implementation(projects.core.network)
    implementation(projects.core.data)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit4)
}
