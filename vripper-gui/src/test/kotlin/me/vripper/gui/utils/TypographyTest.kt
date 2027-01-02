package me.vripper.gui.utils

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

class TypographyTest {

    private val css: String by lazy {
        val stream = Typography::class.java.getResourceAsStream("/me/vripper/gui/typography.css")
            ?: error("Missing /me/vripper/gui/typography.css on the classpath")
        stream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    @Test
    fun `typography tokens are em based and use the documented scale`() {
        val blocks = Regex("""\.([a-z0-9-]+)\s*\{([^}]*)\}""").findAll(css)
            .associate { it.groupValues[1] to it.groupValues[2] }

        val expectedSizes = mapOf(
            Typography.PAGE_TITLE to "1.5em",
            Typography.HEADING to "1.15em",
            Typography.ITEM_TITLE to "1em",
            Typography.SECONDARY to "0.9em",
            Typography.META to "0.8em",
            Typography.CAPTION to "0.75em",
            Typography.OVERLINE to "0.75em",
        )
        expectedSizes.forEach { (token, expected) ->
            val block = blocks[token]
            assertNotNull(block, "Missing .$token in typography.css")
            val size = Regex("""-fx-font-size:\s*([^;]+);""")
                .find(block!!)
                ?.groupValues
                ?.get(1)
                ?.trim()
            assertEquals(expected, size, "Unexpected size for .$token")
        }

        listOf(Typography.WEIGHT_SEMIBOLD, Typography.WEIGHT_BOLD, Typography.MONO).forEach { token ->
            assertTrue(token in blocks, "Missing .$token in typography.css")
        }

        val allSizes = Regex("""-fx-font-size:\s*([^;]+);""").findAll(css)
            .map { it.groupValues[1].trim() }
            .toList()
        assertTrue(allSizes.isNotEmpty(), "typography.css must declare font sizes")
        allSizes.forEach { size ->
            assertTrue(
                size.endsWith("em") && size != "0em",
                "Typography sizes must be relative em values, found $size",
            )
        }

        val weights = Regex("""-fx-font-weight:\s*([^;]+);""").findAll(css)
            .map { it.groupValues[1].trim() }
            .toSet()
        assertEquals(setOf("600", "700"), weights, "Only supported numeric weights belong in typography.css")
    }

    @Test
    fun `kotlin sources use typography tokens instead of inline or legacy font styling`() {
        val sourceRoot = findModuleRoot().resolve("src/main/kotlin")
        val forbidden = Regex(
            """-fx-font(?:-(?:size|weight|family))?\s*:|\bStyles\.(TEXT_SMALL|TEXT_CAPTION|TEXT_BOLD|TEXT_BOLDER|TEXT_NORMAL|TITLE_[1-4])\b"""
        )
        val violations = mutableListOf<String>()

        Files.walk(sourceRoot).use { paths ->
            paths
                .filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".kt") }
                .filter { it.fileName.toString() != "AppThemeManager.kt" }
                .forEach { file ->
                    val relative = sourceRoot.relativize(file).toString().replace('\\', '/')
                    Files.readAllLines(file).forEachIndexed { lineNumber, line ->
                        if (forbidden.containsMatchIn(line)) {
                            violations.add("$relative:${lineNumber + 1}: ${line.trim()}")
                        }
                    }
                }
        }

        assertTrue(
            violations.isEmpty(),
            "Use me.vripper.gui.utils.Typography tokens and typography.css for app text:\n" +
                    violations.joinToString("\n"),
        )
    }

    @Test
    fun `table list and grid share the same semantic typography roles`() {
        val moduleRoot = findModuleRoot()
        val views = listOf(
            "cells/PostsTableCells.kt",
            "views/PostsListView.kt",
            "views/PostsGridView.kt",
        )
        val requiredRoles = listOf(
            Typography.ITEM_TITLE,
            Typography.META,
            Typography.CAPTION,
        )
        val sharedBadge = Files.readString(
            moduleRoot.resolve("src/main/kotlin/me/vripper/gui/components/AutomationStateBadge.kt")
        )
        val sharedPill = Files.readString(
            moduleRoot.resolve("src/main/kotlin/me/vripper/gui/components/StatusPills.kt")
        )
        val sharedBadgeHasCaption = "StatusPill" in sharedBadge &&
                "Typography.${roleName(Typography.CAPTION)}" in sharedPill

        views.forEach { relative ->
            val source = Files.readString(moduleRoot.resolve("src/main/kotlin/me/vripper/gui/components/$relative"))
            requiredRoles.forEach { role ->
                val direct = "Typography.${roleName(role)}" in source
                val viaSharedBadge = role == Typography.CAPTION &&
                        "AutomationStateBadge" in source &&
                        sharedBadgeHasCaption
                assertTrue(
                    direct || viaSharedBadge,
                    "$relative must use the shared Typography.${roleName(role)} role",
                )
            }
        }
    }

    private fun roleName(styleClass: String): String = when (styleClass) {
        Typography.PAGE_TITLE -> "PAGE_TITLE"
        Typography.HEADING -> "HEADING"
        Typography.ITEM_TITLE -> "ITEM_TITLE"
        Typography.SECONDARY -> "SECONDARY"
        Typography.META -> "META"
        Typography.CAPTION -> "CAPTION"
        Typography.OVERLINE -> "OVERLINE"
        else -> error("Unknown typography token $styleClass")
    }

    private fun findModuleRoot(): Path {
        var current: Path? = Paths.get("").toAbsolutePath()
        while (current != null) {
            if (current.fileName?.toString() == "vripper-gui" &&
                Files.isDirectory(current.resolve("src/main/kotlin"))
            ) {
                return current
            }
            val nested = current.resolve("vripper-gui")
            if (Files.isDirectory(nested.resolve("src/main/kotlin"))) {
                return nested
            }
            current = current.parent
        }
        error("Could not locate vripper-gui module from ${Paths.get("").toAbsolutePath()}")
    }
}
