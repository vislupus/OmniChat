package com.vislupus.omnichat

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vislupus.omnichat.data.db.OmniDatabase
import com.vislupus.omnichat.data.files.FileStore
import com.vislupus.omnichat.data.model.MessageStatus
import com.vislupus.omnichat.data.repo.ChatRepository
import com.vislupus.omnichat.data.repo.MemoryRepository
import com.vislupus.omnichat.data.repo.NewConversation
import com.vislupus.omnichat.data.model.MemorySource
import com.vislupus.omnichat.llm.Citation
import com.vislupus.omnichat.llm.ModelRef
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs against a throw-away database file (never the user's real data).
 * Run with: build-release.bat is not needed; use Android Studio or
 * gradlew :app:connectedDebugAndroidTest with a test device.
 */
@RunWith(AndroidJUnit4::class)
class DatabaseInstrumentedTest {
    private lateinit var db: OmniDatabase
    private lateinit var chats: ChatRepository
    private lateinit var memory: MemoryRepository

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        ctx.deleteDatabase(OmniDatabase.NAME + "-test")
        db = TestDatabase(ctx)
        chats = ChatRepository(db, FileStore(ctx))
        memory = MemoryRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun conversationLifecycle() = runBlocking {
        val model = ModelRef("anthropic", "claude-test")
        val id = chats.createConversation(NewConversation(title = "Test", model = model))
        val userId = chats.insertUserMessage(id, "Hello", emptyList())
        val replyId = chats.insertAssistantPlaceholder(id, model)
        chats.saveStreamingProgress(replyId, "Hi th")
        chats.finishAssistantMessage(replyId, "Hi there", MessageStatus.DONE, null, listOf(Citation("https://a.b", "AB")), 10, 3)

        val messages = chats.getMessages(id)
        assertEquals(listOf(userId, replyId), messages.map { it.id })
        assertEquals("Hi there", messages[1].content)
        assertEquals(Citation("https://a.b", "AB"), messages[1].citations.single())
        assertEquals(model, chats.getConversation(id)?.model)

        chats.editAndResendPrep(id, userId)
        assertEquals(1, chats.getMessages(id).size)

        chats.deleteConversation(id)
        assertNull(chats.getConversation(id))
        assertTrue(chats.getMessages(id).isEmpty())
    }

    @Test
    fun interruptedStreamsAreRecovered() = runBlocking {
        val model = ModelRef("openai", "gpt-test")
        val id = chats.createConversation(NewConversation(title = "T", model = model))
        val partial = chats.insertAssistantPlaceholder(id, model)
        chats.saveStreamingProgress(partial, "half an answ")
        val empty = chats.insertAssistantPlaceholder(id, model)
        chats.recoverInterruptedMessages()
        val byId = chats.getMessages(id).associateBy { it.id }
        assertEquals(MessageStatus.STOPPED, byId.getValue(partial).status)
        assertEquals(MessageStatus.ERROR, byId.getValue(empty).status)
    }

    @Test
    fun memoryDeduplicates() = runBlocking {
        memory.add("Lives in Sofia.", MemorySource.MANUAL, null)
        memory.add("lives in sofia.", MemorySource.AUTO, null)
        assertEquals(1, memory.all().size)
    }

    @Test
    fun upgradeFromVersion1KeepsDataAndAddsColumns() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val name = OmniDatabase.NAME + "-upgrade-test"
        ctx.deleteDatabase(name)
        // Build a version-1 file exactly as app 1.0.0 created it.
        val file = ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            com.vislupus.omnichat.data.db.Schema.v1.forEach(old::execSQL)
            old.execSQL("INSERT INTO conversations (uuid, title, created_at, updated_at) VALUES ('u1', 'Old chat', 1, 1)")
            old.version = 1
        }
        val upgraded = object : OmniDatabase(ctx, name) {}
        try {
            val repo = ChatRepository(upgraded, FileStore(ctx))
            val conv = repo.getConversation(1)
            assertEquals("Old chat", conv?.title)
            assertEquals(com.vislupus.omnichat.llm.ThinkingLevel.AUTO, conv?.thinking)
            repo.setThinking(1, com.vislupus.omnichat.llm.ThinkingLevel.HIGH)
            assertEquals(com.vislupus.omnichat.llm.ThinkingLevel.HIGH, repo.getConversation(1)?.thinking)
            val reply = repo.insertAssistantPlaceholder(1, ModelRef("openai", "gpt-test"))
            repo.finishAssistantMessage(reply, "ok", MessageStatus.DONE, null, emptyList(), 5, 2, 1234L)
            assertEquals(1234L, repo.getMessage(reply)?.durationMs)
        } finally {
            upgraded.close()
            ctx.deleteDatabase(name)
        }
    }

    private class TestDatabase(ctx: android.content.Context) : OmniDatabase(ctx, OmniDatabase.NAME + "-test")

    private suspend fun ChatRepository.editAndResendPrep(conversationId: Long, userMessageId: Long) =
        deleteMessagesAfter(conversationId, userMessageId)
}
