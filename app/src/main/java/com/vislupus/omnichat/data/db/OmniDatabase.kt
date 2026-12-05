package com.vislupus.omnichat.data.db

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext

/**
 * The single SQLite database (app-private storage, WAL, foreign keys on).
 * Schema changes MUST add a forward migration in [onUpgrade]; destructive resets are forbidden.
 */
open class OmniDatabase(context: Context, name: String = NAME) : SQLiteOpenHelper(context.applicationContext, name, null, VERSION) {

    private val changes = MutableSharedFlow<Set<String>>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        Schema.v1.forEach(db::execSQL)
        Schema.v2.forEach(db::execSQL)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Forward-only, additive migrations. Each step must be safe on data written by the previous version.
        if (oldVersion < 2) Schema.v2.forEach(db::execSQL)
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw IllegalStateException("Database downgrade $oldVersion -> $newVersion is not supported; install the newer app version.")
    }

    /** Runs [block] on the IO dispatcher. */
    suspend fun <T> read(block: (SQLiteDatabase) -> T): T = withContext(Dispatchers.IO) { block(readableDatabase) }

    /** Runs [block] in a transaction on IO and notifies observers of [tables] afterwards. */
    suspend fun <T> write(vararg tables: String, block: (SQLiteDatabase) -> T): T = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.beginTransaction()
        val result = try {
            val r = block(db)
            db.setTransactionSuccessful()
            r
        } finally {
            db.endTransaction()
        }
        notifyChanged(*tables)
        result
    }

    /** Writes without notifying observers (used for high-frequency streaming flushes). */
    suspend fun <T> writeQuiet(block: (SQLiteDatabase) -> T): T = withContext(Dispatchers.IO) { block(writableDatabase) }

    fun notifyChanged(vararg tables: String) {
        if (tables.isNotEmpty()) changes.tryEmit(tables.toSet())
    }

    /** Re-runs [query] whenever one of [tables] changes (and once at start). */
    fun <T> observe(vararg tables: String, query: (SQLiteDatabase) -> T): Flow<T> {
        val watched = tables.toSet()
        return changes
            .filter { changed -> changed.any { it in watched } }
            .map { }
            .onStart { emit(Unit) }
            .conflate()
            .map { query(readableDatabase) }
            .flowOn(Dispatchers.IO)
    }

    companion object {
        const val NAME = "omnichat.db"
        const val VERSION = 2

        const val T_CONVERSATIONS = "conversations"
        const val T_MESSAGES = "messages"
        const val T_ATTACHMENTS = "attachments"
        const val T_PERSONAS = "personas"
        const val T_MEMORIES = "memories"
        const val T_CUSTOM_PROVIDERS = "custom_providers"
        const val T_MODEL_CACHE = "model_cache"
        const val T_IMAGES = "generated_images"
    }
}

object Schema {
    /** v2 (app 1.1.0): per-chat thinking level and reply duration. */
    val v2 = listOf(
        "ALTER TABLE conversations ADD COLUMN thinking TEXT",
        "ALTER TABLE messages ADD COLUMN duration_ms INTEGER",
    )

    val v1 = listOf(
        """
        CREATE TABLE conversations (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            uuid TEXT NOT NULL UNIQUE,
            title TEXT NOT NULL,
            mode TEXT NOT NULL DEFAULT 'chat',
            provider_id TEXT,
            model_id TEXT,
            compare_models TEXT,
            system_prompt TEXT,
            persona_id INTEGER REFERENCES personas(id) ON DELETE SET NULL,
            temperature REAL,
            web_search INTEGER NOT NULL DEFAULT 0,
            use_memory INTEGER NOT NULL DEFAULT 1,
            pinned INTEGER NOT NULL DEFAULT 0,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL
        )
        """.trimIndent(),
        "CREATE INDEX idx_conversations_order ON conversations(pinned, updated_at)",
        """
        CREATE TABLE messages (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            uuid TEXT NOT NULL UNIQUE,
            conversation_id INTEGER NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
            role TEXT NOT NULL,
            content TEXT NOT NULL DEFAULT '',
            provider_id TEXT,
            model_id TEXT,
            status TEXT NOT NULL DEFAULT 'done',
            error TEXT,
            citations TEXT,
            input_tokens INTEGER,
            output_tokens INTEGER,
            created_at INTEGER NOT NULL
        )
        """.trimIndent(),
        "CREATE INDEX idx_messages_conversation ON messages(conversation_id, id)",
        """
        CREATE TABLE attachments (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            uuid TEXT NOT NULL UNIQUE,
            message_id INTEGER NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
            kind TEXT NOT NULL,
            mime_type TEXT NOT NULL,
            file_name TEXT NOT NULL,
            rel_path TEXT NOT NULL,
            size_bytes INTEGER NOT NULL,
            width INTEGER,
            height INTEGER,
            created_at INTEGER NOT NULL
        )
        """.trimIndent(),
        "CREATE INDEX idx_attachments_message ON attachments(message_id)",
        """
        CREATE TABLE personas (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            uuid TEXT NOT NULL UNIQUE,
            name TEXT NOT NULL,
            emoji TEXT NOT NULL DEFAULT '',
            system_prompt TEXT NOT NULL,
            provider_id TEXT,
            model_id TEXT,
            temperature REAL,
            web_search INTEGER NOT NULL DEFAULT 0,
            sort_order INTEGER NOT NULL DEFAULT 0,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL
        )
        """.trimIndent(),
        """
        CREATE TABLE memories (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            uuid TEXT NOT NULL UNIQUE,
            content TEXT NOT NULL,
            source TEXT NOT NULL DEFAULT 'manual',
            conversation_uuid TEXT,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL
        )
        """.trimIndent(),
        """
        CREATE TABLE custom_providers (
            id TEXT PRIMARY KEY,
            name TEXT NOT NULL,
            base_url TEXT NOT NULL,
            created_at INTEGER NOT NULL
        )
        """.trimIndent(),
        """
        CREATE TABLE model_cache (
            provider_id TEXT NOT NULL,
            model_id TEXT NOT NULL,
            display_name TEXT NOT NULL,
            created INTEGER,
            kind TEXT NOT NULL DEFAULT 'CHAT',
            favorite INTEGER NOT NULL DEFAULT 0,
            manual INTEGER NOT NULL DEFAULT 0,
            fetched_at INTEGER NOT NULL,
            PRIMARY KEY (provider_id, model_id)
        )
        """.trimIndent(),
        """
        CREATE TABLE generated_images (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            uuid TEXT NOT NULL UNIQUE,
            provider_id TEXT NOT NULL,
            model_id TEXT NOT NULL,
            prompt TEXT NOT NULL,
            rel_path TEXT NOT NULL,
            mime_type TEXT NOT NULL,
            width INTEGER,
            height INTEGER,
            created_at INTEGER NOT NULL
        )
        """.trimIndent(),
        "CREATE INDEX idx_images_created ON generated_images(created_at)",
    )
}

// ---- Cursor / ContentValues helpers ----

fun Cursor.str(col: String): String? = getColumnIndexOrThrow(col).let { if (isNull(it)) null else getString(it) }
fun Cursor.strReq(col: String): String = getString(getColumnIndexOrThrow(col))
fun Cursor.long(col: String): Long = getLong(getColumnIndexOrThrow(col))
fun Cursor.longOrNull(col: String): Long? = getColumnIndexOrThrow(col).let { if (isNull(it)) null else getLong(it) }
fun Cursor.intOrNull(col: String): Int? = getColumnIndexOrThrow(col).let { if (isNull(it)) null else getInt(it) }
fun Cursor.doubleOrNull(col: String): Double? = getColumnIndexOrThrow(col).let { if (isNull(it)) null else getDouble(it) }
fun Cursor.bool(col: String): Boolean = getInt(getColumnIndexOrThrow(col)) != 0

inline fun <T> Cursor.mapAll(block: (Cursor) -> T): List<T> = use {
    val out = ArrayList<T>(it.count.coerceAtLeast(0))
    while (it.moveToNext()) out += block(it)
    out
}

fun ContentValues.putOrNull(key: String, value: String?) = if (value == null) putNull(key) else put(key, value)
fun ContentValues.putOrNull(key: String, value: Long?) = if (value == null) putNull(key) else put(key, value)
fun ContentValues.putOrNull(key: String, value: Int?) = if (value == null) putNull(key) else put(key, value)
fun ContentValues.putOrNull(key: String, value: Double?) = if (value == null) putNull(key) else put(key, value)
fun ContentValues.putBool(key: String, value: Boolean) = put(key, if (value) 1 else 0)
