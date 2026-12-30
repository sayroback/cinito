package org.cinito.online.ui.library

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Spacing ratchet test (§6.8.6 of docs/LIBRARY_REDESIGN.md).
 *
 * Ensures raw `.dp` literals and off-scale ("odd") `.dp` literals in
 * `ui/library/` Kotlin files never exceed the measured baseline while files are
 * incrementally migrated to `CinemaSpacing` / `CinemaSizes`.
 */
class SpacingRatchetTest {

    @Test
    fun totalDpLiteralsDoNotExceedBaseline() {
        val files = librarySourceFiles()
        val totalDp = files.sumOf { file -> DP_LITERAL_REGEX.findAll(file.readText()).count() }
        assertTrue(
            "Total .dp literals in ui/library/*.kt ($totalDp) exceeded baseline ($BASELINE_TOTAL_DP). " +
                "Use CinemaSpacing/CinemaSizes tokens instead of raw .dp literals.",
            totalDp <= BASELINE_TOTAL_DP,
        )
    }

    @Test
    fun totalOddDpLiteralsDoNotExceedBaseline() {
        val files = librarySourceFiles()
        val totalOdd = files.sumOf { file -> ODD_DP_LITERAL_REGEX.findAll(file.readText()).count() }
        assertTrue(
            "Total off-scale .dp literals in ui/library/*.kt ($totalOdd) exceeded baseline ($BASELINE_TOTAL_ODD_DP). " +
                "Map off-scale values to CinemaSpacing/CinemaSizes per §6.6.",
            totalOdd <= BASELINE_TOTAL_ODD_DP,
        )
    }

    @Test
    fun perFileDpAndOddDpLiteralsDoNotExceedBaseline() {
        val files = librarySourceFiles()
        val violations = mutableListOf<String>()

        for (file in files) {
            val content = file.readText()
            val dpCount = DP_LITERAL_REGEX.findAll(content).count()
            val oddMatches = ODD_DP_LITERAL_REGEX.findAll(content).map { it.value }.toList()

            val maxDp = BASELINE_DP_BY_FILE[file.name] ?: 0
            val maxOdd = BASELINE_ODD_DP_BY_FILE[file.name] ?: 0

            if (dpCount > maxDp) {
                violations += "${file.name}: .dp count $dpCount > baseline $maxDp"
            }
            if (oddMatches.size > maxOdd) {
                violations += "${file.name}: odd .dp count ${oddMatches.size} > baseline $maxOdd ($oddMatches)"
            }
        }

        assertTrue(
            "Spacing ratchet regression in ui/library/:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    private fun librarySourceFiles(): List<File> {
        val dir = resolveLibraryDir()
        val files = dir.listFiles { file -> file.isFile && file.extension == "kt" }
            ?.sortedBy { it.name }
            .orEmpty()
        assertTrue("Expected at least one .kt file in ${dir.absolutePath}", files.isNotEmpty())
        return files
    }

    private fun resolveLibraryDir(): File {
        val candidates = listOf(
            File("src/main/java/org/cinito/online/ui/library"),
            File("app/src/main/java/org/cinito/online/ui/library"),
        )
        candidates.firstOrNull { it.isDirectory }?.let { return it }

        var current: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(4) {
            val dir = current ?: return@repeat
            val fromModule = File(dir, "src/main/java/org/cinito/online/ui/library")
            if (fromModule.isDirectory) return fromModule
            val fromRoot = File(dir, "app/src/main/java/org/cinito/online/ui/library")
            if (fromRoot.isDirectory) return fromRoot
            current = dir.parentFile
        }

        error(
            "Could not locate ui/library source directory from working dir " +
                "${System.getProperty("user.dir")}",
        )
    }

    companion object {
        private val DP_LITERAL_REGEX = Regex("""\b\d+\.dp\b""")
        private val ODD_DP_LITERAL_REGEX = Regex("""\b(3|5|6|7|9|10|11|13|14|15|18|20|22|28)\.dp\b""")

        private const val BASELINE_TOTAL_DP = 210
        private const val BASELINE_TOTAL_ODD_DP = 94

        private val BASELINE_DP_BY_FILE = mapOf(
            "GalleryLibraryScreen.kt" to 76,
            "LibraryGalleryModels.kt" to 0,
            "MediaDetailsScreen.kt" to 61,
            "VerifiedTracksCard.kt" to 73,
        )

        private val BASELINE_ODD_DP_BY_FILE = mapOf(
            "GalleryLibraryScreen.kt" to 21,
            "LibraryGalleryModels.kt" to 0,
            "MediaDetailsScreen.kt" to 27,
            "VerifiedTracksCard.kt" to 46,
        )
    }
}
