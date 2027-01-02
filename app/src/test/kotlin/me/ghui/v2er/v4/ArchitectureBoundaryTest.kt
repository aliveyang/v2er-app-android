package me.ghui.v2er.v4

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Lightweight, zero-dependency architecture boundary guard for `v4` modules.
 *
 * Ensures UI and feature layers do not regress into forbidden cross-layer couplings.
 */
class ArchitectureBoundaryTest {

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Could not locate repository root (settings.gradle.kts)")
    }

    private fun kotlinMainFiles(root: File, relativeDir: String): List<File> {
        val target = File(root, relativeDir)
        if (!target.isDirectory) return emptyList()
        return target.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.path.contains("${File.separator}src${File.separator}main${File.separator}") }
            .toList()
    }

    private fun importsOf(file: File): List<String> =
        file.readLines()
            .map { it.trim() }
            .filter { it.startsWith("import ") }
            .map { it.removePrefix("import ").substringBefore(" as ").trim() }

    @Test
    fun uiAndFeatureModules_doNotImportOkHttpEnginesOrSites() {
        val root = repoRoot()
        val files = kotlinMainFiles(root, "feature") + kotlinMainFiles(root, "core/ui")
        assertTrue("Expected Kotlin source files under feature/ and core/ui/", files.isNotEmpty())

        val violations = mutableListOf<String>()
        for (file in files) {
            val relPath = file.relativeTo(root).path
            for (imp in importsOf(file)) {
                if (imp.startsWith("okhttp3.") ||
                    imp.startsWith("me.ghui.v2er.v4.engine.") ||
                    imp.startsWith("me.ghui.v2er.v4.site.")
                ) {
                    violations += "$relPath imports $imp"
                }
            }
        }
        assertTrue(
            "Cross-layer boundary violations found:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun gradleModuleDependencies_respectArchitectureDag() {
        val root = repoRoot()
        val violations = mutableListOf<String>()

        fun checkBuildFile(relativePath: String, forbiddenTokens: List<String>) {
            val file = File(root, relativePath)
            assertTrue("Missing build file: $relativePath", file.isFile)
            val content = file.readText()
            for (token in forbiddenTokens) {
                if (content.contains(token)) {
                    violations += "$relativePath must not depend on $token"
                }
            }
        }

        // :site:* 不得反向依赖 :core:data 或其他站点
        checkBuildFile("site/linuxdo/build.gradle.kts", listOf("projects.core.data", "projects.site."))
        checkBuildFile("site/v2ex/build.gradle.kts", listOf("projects.core.data", "projects.site."))

        // :feature:* 不得依赖 :site:* 或 :engine:*，且 gallery/settings 不得直接依赖 :core:network
        checkBuildFile("feature/forum/build.gradle.kts", listOf("projects.site.", "projects.engine."))
        checkBuildFile("feature/gallery/build.gradle.kts", listOf("projects.site.", "projects.engine.", "projects.core.network"))
        checkBuildFile("feature/settings/build.gradle.kts", listOf("projects.site.", "projects.engine.", "projects.core.network"))

        // :core:forum-api 为纯 JVM 契约层，禁止 Android / OkHttp / Jsoup / Compose
        checkBuildFile(
            "core/forum-api/build.gradle.kts",
            listOf("v2er.android.", "okhttp", "jsoup", "compose"),
        )

        assertTrue(
            "Gradle dependency boundary violations found:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun screenComposables_doNotImportSiteCookieStoreDirectly() {
        val root = repoRoot()
        val screenFiles = (kotlinMainFiles(root, "feature") + kotlinMainFiles(root, "core/ui"))
            .filter { it.name.endsWith("Screen.kt") }
        assertTrue("Expected *Screen.kt files under feature/ and core/ui/", screenFiles.isNotEmpty())

        val violations = mutableListOf<String>()
        for (file in screenFiles) {
            val relPath = file.relativeTo(root).path
            for (imp in importsOf(file)) {
                if (imp == "me.ghui.v2er.v4.core.network.SiteCookieStore") {
                    violations += "$relPath imports $imp"
                }
            }
        }
        assertTrue(
            "Screen composables must not import SiteCookieStore directly:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }
}
