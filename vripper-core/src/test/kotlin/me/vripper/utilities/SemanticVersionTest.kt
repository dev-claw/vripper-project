package me.vripper.utilities

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SemanticVersionTest {

    @Test
    fun `parses full and partial versions`() {
        assertEquals(SemanticVersion(1, 2, 3), SemanticVersion.parse("1.2.3"))
        assertEquals(SemanticVersion(1, 2, 0), SemanticVersion.parse("v1.2"))
        assertEquals(SemanticVersion(2, 0, 0), SemanticVersion.parse("V2"))
        assertEquals(SemanticVersion(0, 0, 1), SemanticVersion.parse("0.0.1"))
    }

    @Test
    fun `trims input and ignores build metadata`() {
        assertEquals(
            SemanticVersion(1, 2, 3, listOf("alpha", "1")),
            SemanticVersion.parse(" 1.2.3-alpha.1+build.5 "),
        )
        assertEquals(SemanticVersion(1, 2, 3), SemanticVersion.parse("1.2.3+meta"))
    }

    @Test
    fun `returns null for invalid versions`() {
        listOf("", "abc", "1..2", "1.2.3-", "1.2.3.4", "v", "-1.0.0").forEach { value ->
            assertNull(SemanticVersion.parse(value), "Expected '$value' to be invalid")
        }
    }

    @Test
    fun `compares major minor and patch numerically`() {
        assertTrue(SemanticVersion.parse("2.0.0")!! > SemanticVersion.parse("1.9.9")!!)
        assertTrue(SemanticVersion.parse("1.10.0")!! > SemanticVersion.parse("1.9.9")!!)
        assertTrue(SemanticVersion.parse("1.2.10")!! > SemanticVersion.parse("1.2.9")!!)
        assertEquals(0, SemanticVersion.parse("1.2.3")!!.compareTo(SemanticVersion.parse("v1.2.3")!!))
    }

    @Test
    fun `orders pre-release identifiers before releases`() {
        assertTrue(SemanticVersion.parse("1.0.0-alpha")!! < SemanticVersion.parse("1.0.0")!!)
        assertTrue(SemanticVersion.parse("1.0.0")!! > SemanticVersion.parse("1.0.0-rc.1")!!)
    }

    @Test
    fun `compares pre-release identifiers using semver rules`() {
        val ordered = listOf(
            "1.0.0-alpha",
            "1.0.0-alpha.1",
            "1.0.0-alpha.beta",
            "1.0.0-beta",
            "1.0.0-beta.2",
            "1.0.0-beta.11",
            "1.0.0-rc.1",
            "1.0.0",
        ).map { SemanticVersion.parse(it)!! }

        ordered.zipWithNext { left, right ->
            assertTrue(left < right, "Expected $left to be lower than $right")
        }
    }

    @Test
    fun `numeric identifiers sort before text identifiers`() {
        assertTrue(SemanticVersion.parse("1.0.0-1")!! < SemanticVersion.parse("1.0.0-alpha")!!)
        assertTrue(SemanticVersion.parse("1.0.0-a")!! < SemanticVersion.parse("1.0.0-b")!!)
    }
}
