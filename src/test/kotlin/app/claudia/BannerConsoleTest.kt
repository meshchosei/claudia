package app.claudia

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Konsole: führender Zeilenumbruch vor dem ASCII-Banner, Banner-Zeichen selbst unverändert. */
class BannerConsoleTest {
    @Test fun bannerOutputStartsOnItsOwnLine() {
        listOf(Banner.startText(), Banner.help(), Banner.version(), Banner.TEXT).forEach { t ->
            val c = Banner.console(t)
            assertTrue(c.startsWith("\n" + Banner.TEXT)); assertEquals(t, c.removePrefix("\n"))
        }
        // erste Banner-Zeile steht in Zeile 2 linksbündig (nicht hinter dem Prompt)
        assertEquals(Banner.TEXT.lines().first(), Banner.console(Banner.startText()).lines()[1])
        // ohne Banner (abgesicherter Klon, Statuszeilen) kein zusätzlicher Umbruch
        assertEquals(Banner.quiet(), Banner.console(Banner.quiet()))
        assertEquals("MCP-Server: x\n", Banner.console("MCP-Server: x\n"))
        // Banner-Datei unverändert gegenüber dem Banner-Text
        assertEquals(File("src/main/resources/banner.txt").readText(), Banner.TEXT)
    }
}
