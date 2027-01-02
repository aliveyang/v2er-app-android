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
        var dir = File(System.getProperty("user.dir") ?: ".")
        while (dir.parentFile != null) {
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
    fun uiAndFeatureModules_doNotImportOkHttpOrConcreteEngines() {
        val root = repoRoot()
        val files = kotlinMainFiles(root, "feature") + kotlinMainFiles(root, "core/ui")
        assertTrue("Expected Kotlin source files under feature/ and core/ui/", files.isNotEmpty())

        val violations = mutableListOf<String>()
        for (file in files) {
            val relPath = file.relativeTo(root).path
            for (imp in importsOf(file)) {
                if (imp.startsWith("okhttp3.")) {
                    violations += "$relPath imports $imp"
                }
                if (imp.startsWith("me.ghui.v2er.v4.engine.")) {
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
