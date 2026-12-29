import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `kotlin-dsl`
}

group = "me.ghui.v2er.v3.buildlogic"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    compileOnly(libs.android.gradlePlugin)
    compileOnly(libs.kotlin.gradlePlugin)
    compileOnly(libs.compose.gradlePlugin)
    compileOnly(libs.ksp.gradlePlugin)
    compileOnly(libs.hilt.gradlePlugin)
}

gradlePlugin {
    plugins {
        register("jvmLibrary") {
            id = "v2er.jvm.library"
            implementationClass = "me.ghui.v2er.v3.buildlogic.JvmLibraryConventionPlugin"
        }
        register("androidApplication") {
            id = "v2er.android.application"
            implementationClass = "me.ghui.v2er.v3.buildlogic.AndroidApplicationConventionPlugin"
        }
        register("androidLibrary") {
            id = "v2er.android.library"
            implementationClass = "me.ghui.v2er.v3.buildlogic.AndroidLibraryConventionPlugin"
        }
        register("androidCompose") {
            id = "v2er.android.compose"
            implementationClass = "me.ghui.v2er.v3.buildlogic.AndroidComposeConventionPlugin"
        }
        register("androidHilt") {
            id = "v2er.android.hilt"
            implementationClass = "me.ghui.v2er.v3.buildlogic.AndroidHiltConventionPlugin"
        }
        register("androidFeature") {
            id = "v2er.android.feature"
            implementationClass = "me.ghui.v2er.v3.buildlogic.AndroidFeatureConventionPlugin"
        }
    }
}
