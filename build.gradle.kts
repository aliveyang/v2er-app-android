plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
}

tasks.register("testAllUnit") {
    group = "verification"
    description = "Runs unit tests for all JVM modules (:test) and Android modules (:testDebugUnitTest)."
    subprojects.forEach { sub ->
        sub.pluginManager.withPlugin("v2er.jvm.library") {
            dependsOn("${sub.path}:test")
        }
        sub.pluginManager.withPlugin("com.android.application") {
            dependsOn("${sub.path}:testDebugUnitTest")
        }
        sub.pluginManager.withPlugin("com.android.library") {
            dependsOn("${sub.path}:testDebugUnitTest")
        }
    }
}
