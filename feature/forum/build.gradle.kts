plugins {
    alias(libs.plugins.v2er.android.library)
    alias(libs.plugins.v2er.android.compose)
    alias(libs.plugins.v2er.android.hilt)
}

android {
    namespace = "me.ghui.v2er.v4.feature.forum"
}

dependencies {
    api(projects.core.forumApi)
    implementation(projects.core.content)
    implementation(projects.core.data)
    implementation(projects.core.network)
    implementation(projects.core.ui)

    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.coil.compose)
    implementation(libs.androidx.compose.material.icons.extended)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.datastore.preferences)
    testImplementation(libs.kotlinx.serialization.json)
}
