package io.github.varunvf.player

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Android reads patterns with another library than the computer that runs these tests, and it's stricter: it rejects a
 * curly bracket that stands for itself without a backslash, which crashes the app.
 */
class AndroidPatternsTest {
    private val pattern = Regex("(?:Regex|Pattern\\.compile)\\(\\s*(?:\"\"\"(.*?)\"\"\"|\"((?:\\\\.|[^\"\\\\])*)\")", RegexOption.DOT_MATCHES_ALL)

    /** What may have curly brackets, or hide them: escapes such as \\} and \\p{L}, sets such as [}], text put in by Kotlin, and counts such as {1,2}. */
    private val allowed = Regex("""\\[pP]\{\w+\}|\\.|\[(?:\\.|[^\]\\])*\]|\$\{\w+\}|\{\d+(?:,\d*)?\}""")

    private fun isRejected(pattern: String) = allowed.replace(pattern, "").any { it in "{}" }

    @Test
    fun `finds what Android rejects`() {
        assertTrue(isRejected("""^\{\w+}$"""))
        assertTrue(isRejected("a{b"))
        assertEquals(listOf(false, false, false), listOf("""^\{\w+\}$""", """\p{L}{3}""", "[{}]{2,}").map(::isRejected))
    }

    @Test
    fun `has no patterns that Android rejects`() {
        val found = File("src/main/java").walk().filter { it.extension == "kt" }.flatMap { file ->
            pattern.findAll(file.readText()).map { match ->
                file.name to (match.groups[1]?.value ?: match.groupValues[2].replace("\\\\", "\\"))
            }
        }.toList()
        assertTrue("Only found ${found.size}", found.size > 30)
        assertEquals(emptyList<Any>(), found.filter { (_, text) -> isRejected(text) })
    }
}
