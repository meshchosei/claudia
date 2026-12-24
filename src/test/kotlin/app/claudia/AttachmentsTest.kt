package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.agent.Attachment
import app.claudia.agent.Attachments
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.ui.ATTACHMENT_REMOVE
import app.claudia.ui.ATTACH_BUTTON
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.FilePickers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

/** Dateien & Bilder im Chat anhängen: Laden, strukturierter Text, Bild-Content-Parts bzw. Hinweis, Chips. */
class AttachmentsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val oldPicker = FilePickers.attach
    @After fun tearDown() { apps.forEach { it.shutdown() }; FilePickers.attach = oldPicker }

    /** 1×1-PNG. */
    private val png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==")

    private fun files(): Map<String, File> {
        val d = tmp.newFolder("in")
        return mapOf(
            "kt" to File(d, "Main.kt").apply { writeText("fun main() {\n    println(\"Grüße\")\n}\n") },
            "log" to File(d, "server.log").apply { writeText("ERROR x\nWARN y\n") },
            "png" to File(d, "screen.png").apply { writeBytes(png) },
            "bin" to File(d, "prog.bin").apply { writeBytes(byteArrayOf(0, 1, 2, 0, 5)) },
            "pdf" to File(d, "doc.pdf").apply { writeText("%PDF") },
            "big" to File(d, "huge.png").apply { writeBytes(ByteArray((Attachments.MAX_IMAGE_BYTES + 1).toInt())) },
        )
    }

    @Test fun loadsTextAndImagesRejectsOthers() {
        val f = files()
        Attachments.load(f.getValue("kt")).getOrThrow().let { assertEquals(Attachment.Kind.TEXT, it.kind); assertTrue(it.text!!.contains("Grüße")) }
        Attachments.load(f.getValue("png")).getOrThrow().let { assertTrue(it.isImage); assertEquals("image/png", it.mime); assertTrue(it.base64!!.isNotEmpty()) }
        listOf("txt", "md", "log", "json", "kt", "py", "sh", "csv").forEach { assertTrue(it, it in Attachments.TEXT_TYPES) }
        listOf("png", "jpg", "jpeg", "webp").forEach { assertTrue(it, it in Attachments.IMAGE_TYPES) }
        assertTrue(Attachments.load(f.getValue("bin")).exceptionOrNull()!!.message!!.contains("nicht unterstützt"))
        assertTrue(Attachments.load(f.getValue("pdf")).exceptionOrNull()!!.message!!.contains("nicht unterstützt"))
        assertTrue(Attachments.load(f.getValue("big")).exceptionOrNull()!!.message!!.contains("Bild zu groß"))
        // sehr lange Textdatei wird gekürzt
        val long = File(tmp.root, "lang.txt").apply { writeText("x".repeat(Attachments.MAX_TEXT_CHARS + 50)) }
        Attachments.load(long).getOrThrow().let { assertTrue(it.truncated); assertEquals(Attachments.MAX_TEXT_CHARS, it.text!!.length) }
        // Drop liefert file:-URIs
        assertEquals(listOf(f.getValue("kt")), Attachments.filesFromDrop(listOf(f.getValue("kt").toURI().toString(), "file:/gibt/es/nicht")))
    }

    @Test fun textIsAttachedStructuredAndImagesBecomeContentParts() {
        val f = files()
        val list = listOf(f.getValue("kt"), f.getValue("log"), f.getValue("png")).map { Attachments.load(it).getOrThrow() }
        val m = Attachments.userMessage("Was ist hier falsch?", list)
        val text = m.getString("content")
        assertTrue(text.startsWith("Was ist hier falsch?"))
        assertTrue(text.contains("--- Anhang: Main.kt (") && text.contains("```kotlin\nfun main() {") && text.contains("--- Ende Anhang: Main.kt ---"))
        assertTrue(text.contains("--- Anhang: server.log") && text.contains("```log\nERROR x"))
        assertTrue(text.contains("[Bild-Anhänge: screen.png"))
        assertFalse("kein Base64 im Text", text.contains("iVBOR"))
        // Vision-Modell: Content-Parts mit image_url (data-URL), interne Felder gehen nicht mit
        val vision = Attachments.wire(listOf(m), vision = true, model = "qwen2.5-vl").single()
        assertFalse(vision.has(Attachments.IMAGES_FIELD))
        val parts = vision.getJSONArray("content")
        assertEquals("text", parts.getJSONObject(0).getString("type"))
        assertEquals("image_url", parts.getJSONObject(1).getString("type"))
        assertTrue(parts.getJSONObject(1).getJSONObject("image_url").getString("url").startsWith("data:image/png;base64,iVBOR"))
        // Text-Modell: klarer Hinweis statt Bild
        val plain = Attachments.wire(listOf(m), vision = false, model = "qwen2.5-coder:7b").single()
        assertFalse(plain.has(Attachments.IMAGES_FIELD))
        assertTrue(plain.getString("content").contains("Angehängte Bilder (screen.png) wurden NICHT übertragen – das Modell qwen2.5-coder:7b kann keine Bilder"))
        // ohne Bilder bleibt die Nachricht unverändert
        val noImg = JSONObject().put("role", "user").put("content", "hi")
        assertTrue(Attachments.wire(listOf(noImg), true, "x").single() === noImg)
    }

    private class Capture : ChatBackend {
        val sent = mutableListOf<List<JSONObject>>()
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply { sent += messages; return ChatReply("gesehen", emptyList()) }
    }

    private fun claudia(llm: ChatBackend): Claudia {
        val home = tmp.newFolder()
        return Claudia(Config(tmp.newFolder()), FakeHttp(), llm, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()) }
    }

    private fun waitIdle(c: Claudia) = runBlocking { repeat(200) { if (c.busy.value) delay(20) } }

    @Test fun sendWithAttachmentsReachesModelAsPartsOrNote() {
        val f = files()
        val cap = Capture(); val c = claudia(cap)
        // Vision-Modell
        c.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-vl:7b", vision = true))
        assertTrue(c.attach(listOf(f.getValue("kt"), f.getValue("png"), f.getValue("kt"))).isEmpty())   // doppelt → ignoriert
        assertEquals(2, c.attachments.value.size)
        val errs = c.attach(listOf(f.getValue("bin")))
        assertEquals(1, errs.size); assertEquals(2, c.attachments.value.size)
        assertTrue(c.sendWithAttachments("Sieh dir das an")); waitIdle(c)
        assertTrue(c.attachments.value.isEmpty())                                        // nach dem Senden geleert
        val user = cap.sent.last().last { it.optString("role") == "user" }
        assertTrue(user.get("content") is JSONArray)
        assertTrue(user.getJSONArray("content").getJSONObject(0).getString("text").contains("--- Anhang: Main.kt"))
        assertTrue(c.history.events.value.any { it.kind == HistoryEvent.Kind.PROMPT && it.text.contains("📎 Main.kt, screen.png") })
        // Text-Modell: Hinweis an Modell und im Gespräch
        c.newChat()
        c.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b"))
        c.attach(listOf(f.getValue("png")))
        assertTrue(c.sendWithAttachments("")); waitIdle(c)                               // auch ohne Text: nur Anhang
        val u2 = cap.sent.last().last { it.optString("role") == "user" }
        assertTrue(u2.getString("content").contains("wurden NICHT übertragen"))
        assertFalse(cap.sent.last().any { it.has(Attachments.IMAGES_FIELD) })
        assertTrue(c.history.events.value.any { it.kind == HistoryEvent.Kind.SYSTEM && it.text.startsWith("Bilder nicht übertragen: qwen2.5-coder:7b") })
        // detach
        c.attach(listOf(f.getValue("log"))); c.detach(f.getValue("log").absolutePath)
        assertTrue(c.attachments.value.isEmpty())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun paperclipAddsChipsThatCanBeRemoved() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val f = files()
        val c = claudia(Capture())
        FilePickers.attach = { _, done -> done(listOf(f.getValue("kt"), f.getValue("png"), f.getValue("pdf"))) }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle()
        onNodeWithContentDescription(ATTACH_BUTTON).assertIsDisplayed().performClick(); waitForIdle()
        onNodeWithContentDescription("Anhang: Main.kt").assertIsDisplayed()
        onNodeWithContentDescription("Anhang: screen.png").assertIsDisplayed()
        onNodeWithText("Dateityp nicht unterstützt: doc.pdf").assertIsDisplayed()
        onNodeWithText("3 Zeilen", substring = true).assertExists()
        onNodeWithContentDescription(ATTACHMENT_REMOVE + "Main.kt").performClick(); waitForIdle()
        onNodeWithContentDescription("Anhang: Main.kt").assertDoesNotExist()
        assertEquals(listOf("screen.png"), c.attachments.value.map { it.name })
        // Senden ist mit nur einem Anhang möglich
        onNodeWithText("Senden").assertIsDisplayed()
        assertNull(c.attachments.value.firstOrNull { !it.isImage })
    }
}
