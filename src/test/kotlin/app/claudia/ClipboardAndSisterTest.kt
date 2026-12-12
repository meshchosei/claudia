package app.claudia

import app.claudia.core.Config
import app.claudia.i18n.I18n
import app.claudia.llm.LlmDiscovery
import app.claudia.ui.SystemClipboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Kopieren über wl-copy/xclip (AWT nur als Rückfall) und „Schwester“ statt „Agent“ in Texten und System-Prompt. */
class ClipboardAndSisterTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    /** Ausführbares Ersatzprogramm, das stdin samt Argumenten in [out] schreibt. */
    private fun fake(dir: File, name: String, out: File, exit: Int = 0): File = File(dir, name).apply {
        writeText("#!/bin/sh\nprintf '%s\\n' \"\$*\" > '${out.path}.args'\ncat > '${out.path}'\nexit $exit\n"); setExecutable(true)
    }

    @Test fun waylandPrefersWlCopyThenXclipThenAwt() {
        val bin = tmp.newFolder("bin"); val wl = File(bin, "wl.out"); val xc = File(bin, "xc.out")
        fake(bin, "wl-copy", wl); fake(bin, "xclip", xc)
        val awt = mutableListOf<String>()
        val env = mapOf("PATH" to bin.path, "WAYLAND_DISPLAY" to "wayland-0", "DISPLAY" to ":0")
        val clip = SystemClipboard(env, awt = { awt += it; true })
        assertEquals(listOf("wl-copy", "xclip"), clip.commands().map { File(it[0]).name })
        val text = "Grüße 🄯 ∆ – ÄÖÜß\nzweite Zeile"
        assertTrue(clip.copy(text))
        assertEquals(text, wl.readText(Charsets.UTF_8))                                   // reines UTF-8 über stdin
        assertTrue(File(wl.path + ".args").readText().contains("text/plain;charset=utf-8"))
        assertFalse(xc.exists()); assertTrue(awt.isEmpty())
    }

    @Test fun x11UsesXclipClipboardSelection() {
        val bin = tmp.newFolder("bin"); val xc = File(bin, "xc.out")
        fake(bin, "wl-copy", File(bin, "wl.out")); fake(bin, "xclip", xc)
        val awt = mutableListOf<String>()
        val clip = SystemClipboard(mapOf("PATH" to bin.path, "DISPLAY" to ":0"), awt = { awt += it; true })
        assertEquals(listOf("xclip"), clip.commands().map { File(it[0]).name })            // ohne WAYLAND_DISPLAY kein wl-copy
        assertTrue(clip.copy("x11 ✓"))
        assertEquals("x11 ✓", xc.readText(Charsets.UTF_8))
        assertEquals("-selection clipboard -in", File(xc.path + ".args").readText().trim())
        assertTrue(awt.isEmpty())
    }

    @Test fun fallsBackToAwtWhenNoToolOrToolFails() {
        val empty = tmp.newFolder("leer")
        val awt = mutableListOf<String>()
        val none = SystemClipboard(mapOf("PATH" to empty.path, "WAYLAND_DISPLAY" to "wayland-0", "DISPLAY" to ":0"), awt = { awt += it; true })
        assertTrue(none.commands().isEmpty())
        assertTrue(none.copy("a")); assertEquals(listOf("a"), awt)
        // wl-copy scheitert (z. B. kein Compositor) → xclip; scheitern beide → AWT
        val bin = tmp.newFolder("bin"); val xc = File(bin, "xc.out")
        fake(bin, "wl-copy", File(bin, "wl.out"), exit = 1); fake(bin, "xclip", xc)
        assertTrue(SystemClipboard(mapOf("PATH" to bin.path, "WAYLAND_DISPLAY" to "w", "DISPLAY" to ":0"), awt = { awt += it; true }).copy("b"))
        assertEquals("b", xc.readText()); assertEquals(listOf("a"), awt)
        fake(bin, "xclip", xc, exit = 1)
        assertTrue(SystemClipboard(mapOf("PATH" to bin.path, "WAYLAND_DISPLAY" to "w", "DISPLAY" to ":0"), awt = { awt += it; true }).copy("c"))
        assertEquals(listOf("a", "c"), awt)
        // ohne Sitzung (kein DISPLAY/WAYLAND_DISPLAY): gleich AWT
        assertTrue(SystemClipboard(mapOf("PATH" to bin.path)).commands().isEmpty())
    }

    @Test fun hangingToolDoesNotBlock() {
        val bin = tmp.newFolder("bin")
        File(bin, "xclip").apply { writeText("#!/bin/sh\ncat > /dev/null\nsleep 5\n"); setExecutable(true) }   // bleibt wie xclip im Vordergrund
        val t0 = System.nanoTime()
        assertTrue(SystemClipboard(mapOf("PATH" to bin.path, "DISPLAY" to ":0"), awt = { false }, waitMs = 200).copy("x"))
        assertTrue("blockiert", (System.nanoTime() - t0) / 1_000_000 < 2000)
    }

    @Test fun noAgentInVisibleTextsAndPromptForbidsIt() {
        // sichtbare Texte: deutsche Schlüssel und englische Übersetzungen
        val agent = Regex("""(?i)\bagent""")
        // Ausnahme: der System-Check-Abschnitt für fremde CLI-Programme (Claude Code, Codex …) – nicht für CLAUDiA selbst
        val external = setOf("CLI-Agenten / Harnesses")
        val hits = I18n.EN.entries.filter { (de, en) -> de !in external && (agent.containsMatchIn(de) || agent.containsMatchIn(en)) }.map { it.key }
        assertTrue("Agent in Texten: $hits", hits.isEmpty())
        assertFalse(agent.containsMatchIn(Banner.DISCLAIMER)); assertFalse(agent.containsMatchIn(Banner.help()))
        val home = tmp.newFolder("home")
        val c = Claudia(Config(tmp.newFolder("cfg")), FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder("ws")) }
        val p = c.systemPrompt()
        assertTrue(p.contains("Bezeichne dich und andere CLAUDiA-Instanzen niemals als „Agent“ oder „Sub-Agent“, sondern immer als „Schwester“ /"))
        assertTrue(p.contains("„System-Schwester“ bzw. „Klon“."))
        // außer in genau diesem Verbot kommt „Agent“ im Prompt nicht vor
        assertEquals(2, agent.findAll(p).count())
    }
}
