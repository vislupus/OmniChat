package com.vislupus.omnichat.core

import com.vislupus.omnichat.domain.ErrorCodes
import com.vislupus.omnichat.llm.ErrorKind
import com.vislupus.omnichat.llm.PromptBuilder
import com.vislupus.omnichat.llm.WavCodec
import com.vislupus.omnichat.net.EndpointPolicy
import com.vislupus.omnichat.net.HttpClient
import com.vislupus.omnichat.net.SseEvent
import com.vislupus.omnichat.net.SseParser
import com.vislupus.omnichat.voice.SentenceChunker
import com.vislupus.omnichat.voice.SpeechText
import com.vislupus.omnichat.voice.VoiceActivityDetector
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.sin

class PureLogicTest {

    @Test
    fun sseParserHandlesMultilineCommentsAndCrlf() {
        val p = SseParser()
        val out = ArrayList<SseEvent>()
        listOf(": keep-alive", "event: message_start", "data: {\"a\":1}\r", "", "data: line1", "data:line2", "", "data: tail")
            .forEach { l -> p.feed(l)?.let(out::add) }
        p.finish()?.let(out::add)
        assertEquals(SseEvent("message_start", "{\"a\":1}"), out[0])
        assertEquals(SseEvent(null, "line1\nline2"), out[1])
        assertEquals(SseEvent(null, "tail"), out[2])
        assertEquals(3, out.size)
    }

    @Test
    fun endpointPolicy() {
        assertTrue(EndpointPolicy.validate("https://openrouter.ai/api/v1/") is EndpointPolicy.Result.Ok)
        assertEquals("https://openrouter.ai/api/v1", (EndpointPolicy.validate("https://openrouter.ai/api/v1/") as EndpointPolicy.Result.Ok).normalized)
        assertTrue(EndpointPolicy.validate("http://192.168.1.20:11434/v1") is EndpointPolicy.Result.Ok)
        assertTrue(EndpointPolicy.validate("http://localhost:1234/v1") is EndpointPolicy.Result.Ok)
        assertTrue(EndpointPolicy.validate("http://10.0.2.2:11434/v1") is EndpointPolicy.Result.Ok)
        assertEquals(
            EndpointPolicy.Result.Invalid(EndpointPolicy.Reason.CLEARTEXT_PUBLIC_HOST),
            EndpointPolicy.validate("http://api.example.com/v1"),
        )
        assertEquals(EndpointPolicy.Result.Invalid(EndpointPolicy.Reason.SCHEME), EndpointPolicy.validate("ftp://x.y"))
        assertEquals(EndpointPolicy.Result.Invalid(EndpointPolicy.Reason.EMPTY), EndpointPolicy.validate("  "))
        assertFalse(EndpointPolicy.isPrivateHost("172.32.0.1"))
        assertFalse(EndpointPolicy.isPrivateHost("fdroid.org"))
        assertTrue(EndpointPolicy.isAllowedRequestUrl("https://api.openai.com/v1/responses"))
        assertFalse(EndpointPolicy.isAllowedRequestUrl("http://api.openai.com/v1/responses"))
    }

    @Test
    fun errorBodies() {
        assertEquals("Invalid key", HttpClient.extractErrorMessage("""{"error":{"message":"Invalid key","type":"x"}}"""))
        assertEquals("quota", HttpClient.extractErrorMessage("""[{"error":{"code":429,"message":"quota","status":"RESOURCE_EXHAUSTED"}}]"""))
        assertEquals("plain text", HttpClient.extractErrorMessage("plain text"))
        assertNull(HttpClient.extractErrorMessage(""))
        assertEquals(ErrorKind.AUTH, HttpClient.errorFor(401, ByteArray(0)).kind)
        assertEquals(ErrorKind.RATE_LIMIT, HttpClient.errorFor(429, ByteArray(0)).kind)
        val d = ErrorCodes.decode(ErrorCodes.encode(ErrorKind.AUTH, "nope"))!!
        assertEquals("AUTH", d.kind)
        assertEquals("nope", d.detail)
    }

    @Test
    fun memoryFactsParsing() {
        val raw = "Sure! [\"Name is Ivan.\", \"Prefers short answers.\", \"name is ivan\", 42, \"x\"] done"
        val facts = PromptBuilder.parseMemoryFacts(raw, existing = listOf("Prefers short answers"))
        assertEquals(listOf("Name is Ivan."), facts)
        assertTrue(PromptBuilder.parseMemoryFacts("no json", emptyList()).isEmpty())
        assertTrue(PromptBuilder.parseMemoryFacts("[", emptyList()).isEmpty())
    }

    @Test
    fun systemPromptIncludesDateAndMemory() {
        val s = PromptBuilder.systemPrompt("You are kind.", listOf("Lives in Sofia."), LocalDate.of(2026, 12, 1))
        assertTrue(s.startsWith("You are kind."))
        assertTrue(s.contains("2026-12-01 (Tuesday)"))
        assertTrue(s.contains("- Lives in Sofia."))
        val bare = PromptBuilder.systemPrompt(null, emptyList(), LocalDate.of(2026, 12, 1))
        assertFalse(bare.contains("memory"))
    }

    @Test
    fun titles() {
        assertEquals("Hello there", PromptBuilder.titleFrom("  \n# Hello there\nmore", "New chat"))
        assertEquals("New chat", PromptBuilder.titleFrom("   ", "New chat"))
        val long = PromptBuilder.titleFrom("Как да направя мобилно приложение с Kotlin и Jetpack Compose за Android телефони", "x")
        assertTrue(long.endsWith("…"))
        assertTrue(long.length <= 49)
    }

    @Test
    fun speechTextCleansMarkdown() {
        val md = "## Title\n**Bold** and _it_ with `code` and [link](https://a.b).\n```kotlin\nval x = 1\n```\n- item one\nhttps://bare.url/x"
        val s = SpeechText.clean(md)
        assertFalse(s.contains("**"))
        assertFalse(s.contains("val x"))
        assertFalse(s.contains("https://"))
        assertTrue(s.contains("Title"))
        assertTrue(s.contains("Bold and it with code and link."))
        assertTrue(s.contains("item one"))
    }

    @Test
    fun chunkerStartsEarlyAndSkipsCode() {
        val c = SentenceChunker(firstChunkChars = 140, chunkChars = 420)
        val stream = "Здравей! Това е първото изречение. После идва код:\n```python\nprint('hi')\n```\nИ край на отговора."
        val out = ArrayList<String>()
        var i = 0
        while (i < stream.length) {
            i = minOf(stream.length, i + 7)
            out += c.update(stream.substring(0, i))
        }
        out += c.finish()
        assertTrue(out.first().startsWith("Здравей!"))
        val all = out.joinToString(" ")
        assertFalse(all.contains("print"))
        assertTrue(all.contains("И край на отговора."))
        assertTrue(all.contains("първото изречение"))
    }

    @Test
    fun chunkerSplitsLongText() {
        val c = SentenceChunker(firstChunkChars = 50, chunkChars = 100)
        val sentence = "This is a sentence that is fairly long. "
        val text = sentence.repeat(10)
        val out = c.update(text) + c.finish()
        assertTrue(out.size >= 4)
        assertTrue(out.all { it.length <= 110 })
        assertEquals(text.trim().replace(" ", ""), out.joinToString("").replace(" ", ""))
    }

    @Test
    fun chunkerDoesNotSplitDecimals() {
        val c = SentenceChunker(firstChunkChars = 40, chunkChars = 100)
        val out = c.update("The value is 3.14 exactly right now. Next") + c.finish()
        assertEquals("The value is 3.14 exactly right now.", out.first())
    }

    @Test
    fun vadDetectsSpeechThenSilence() {
        val vad = VoiceActivityDetector(frameMs = 20, silenceMs = 400, startTimeoutMs = 5000, maxMs = 30000)
        fun frame(amplitude: Double) = ShortArray(320) { i -> (amplitude * sin(2 * PI * 220 * i / 16000.0)).toInt().toShort() }
        repeat(20) { vad.accept(frame(30.0)) } // quiet room
        assertEquals(VoiceActivityDetector.State.WAITING, vad.state)
        repeat(30) { vad.accept(frame(8000.0)) } // speech
        assertEquals(VoiceActivityDetector.State.SPEAKING, vad.state)
        repeat(25) { vad.accept(frame(30.0)) } // 500 ms silence
        assertEquals(VoiceActivityDetector.State.DONE_SPEECH, vad.state)
    }

    @Test
    fun vadTimesOutWithoutSpeech() {
        val vad = VoiceActivityDetector(frameMs = 20, silenceMs = 400, startTimeoutMs = 1000, maxMs = 30000)
        val quiet = ShortArray(320) { 5 }
        repeat(60) { vad.accept(quiet) }
        assertEquals(VoiceActivityDetector.State.DONE_NO_SPEECH, vad.state)
    }

    @Test
    fun wavRoundTrip() {
        val pcm = ByteArray(1000) { (it % 256).toByte() }
        val wav = WavCodec.encode(pcm, 16000)
        val parsed = WavCodec.parse(wav)!!
        assertEquals(16000, parsed.sampleRate)
        assertArrayEquals(pcm, parsed.pcm)
        assertNull(WavCodec.parse(pcm))
    }
}
