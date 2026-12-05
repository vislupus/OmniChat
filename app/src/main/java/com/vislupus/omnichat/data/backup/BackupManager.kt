package com.vislupus.omnichat.data.backup

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.vislupus.omnichat.BuildConfig
import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.data.db.OmniDatabase
import com.vislupus.omnichat.data.db.OmniDatabase.Companion.T_CONVERSATIONS
import com.vislupus.omnichat.data.db.OmniDatabase.Companion.T_CUSTOM_PROVIDERS
import com.vislupus.omnichat.data.db.OmniDatabase.Companion.T_MEMORIES
import com.vislupus.omnichat.data.db.OmniDatabase.Companion.T_MESSAGES
import com.vislupus.omnichat.data.db.OmniDatabase.Companion.T_PERSONAS
import com.vislupus.omnichat.net.HttpClient
import com.vislupus.omnichat.net.arr
import com.vislupus.omnichat.net.boolOr
import com.vislupus.omnichat.net.forEachObject
import com.vislupus.omnichat.net.intOrNull
import com.vislupus.omnichat.net.longOrNull
import com.vislupus.omnichat.net.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant

data class ImportReport(val conversations: Int, val messages: Int, val personas: Int, val memories: Int, val providers: Int, val skipped: Int)

class BackupException(val reason: Reason) : Exception(reason.name) {
    enum class Reason { UNREADABLE, TOO_LARGE, NOT_OMNICHAT, NEWER_VERSION, CORRUPT }
}

/**
 * Human-readable, versioned JSON backup through the Storage Access Framework.
 * Exported: conversations + messages (text, model, citations), personas, memory,
 * custom provider definitions. NOT exported: API keys, attachment/image binaries.
 * Import merges by stable UUID inside one transaction; existing records are never overwritten.
 */
class BackupManager(private val context: Context, private val db: OmniDatabase) {

    suspend fun export(target: Uri): Int = withContext(Dispatchers.IO) {
        val root = db.read { d -> buildExport(d) }
        val bytes = root.toString(1).toByteArray(Charsets.UTF_8)
        val out = context.contentResolver.openOutputStream(target, "w") ?: throw IOException("Cannot write")
        out.use { it.write(bytes) }
        root.getJSONArray("conversations").length()
    }

    private fun buildExport(d: SQLiteDatabase): JSONObject {
        val root = JSONObject()
            .put("app", "OmniChat")
            .put("schemaVersion", AppConfig.BACKUP_SCHEMA_VERSION)
            .put("appVersion", BuildConfig.VERSION_NAME)
            .put("exportedAt", Instant.now().toString())
            .put("encoding", "UTF-8")
            .put("note", "Timestamps are Unix epoch milliseconds (UTC). API keys and attachment files are not included.")

        val personaUuid = HashMap<Long, String>()
        val personas = JSONArray()
        d.rawQuery("SELECT * FROM personas ORDER BY id", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(c.getColumnIndexOrThrow("id"))
                val uuid = c.getString(c.getColumnIndexOrThrow("uuid"))
                personaUuid[id] = uuid
                personas.put(rowToJson(c, setOf("id")))
            }
        }
        root.put("personas", personas)

        val conversations = JSONArray()
        d.rawQuery("SELECT * FROM conversations ORDER BY id", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(c.getColumnIndexOrThrow("id"))
                val conv = rowToJson(c, setOf("id", "persona_id"))
                val pIdx = c.getColumnIndexOrThrow("persona_id")
                if (!c.isNull(pIdx)) personaUuid[c.getLong(pIdx)]?.let { conv.put("persona_uuid", it) }
                val msgs = JSONArray()
                d.rawQuery("SELECT * FROM messages WHERE conversation_id = ? ORDER BY id", arrayOf(id.toString())).use { m ->
                    while (m.moveToNext()) {
                        val mid = m.getLong(m.getColumnIndexOrThrow("id"))
                        val mj = rowToJson(m, setOf("id", "conversation_id"))
                        val atts = JSONArray()
                        d.rawQuery("SELECT kind, mime_type, file_name, size_bytes FROM attachments WHERE message_id = ?", arrayOf(mid.toString())).use { a ->
                            while (a.moveToNext()) atts.put(rowToJson(a, emptySet()))
                        }
                        if (atts.length() > 0) mj.put("attachments_info", atts)
                        msgs.put(mj)
                    }
                }
                conv.put("messages", msgs)
                conversations.put(conv)
            }
        }
        root.put("conversations", conversations)

        val memories = JSONArray()
        d.rawQuery("SELECT * FROM memories ORDER BY id", null).use { c -> while (c.moveToNext()) memories.put(rowToJson(c, setOf("id"))) }
        root.put("memories", memories)

        val providers = JSONArray()
        d.rawQuery("SELECT * FROM custom_providers ORDER BY created_at", null).use { c -> while (c.moveToNext()) providers.put(rowToJson(c, emptySet())) }
        root.put("customProviders", providers)
        return root
    }

    private fun rowToJson(c: android.database.Cursor, skip: Set<String>): JSONObject {
        val o = JSONObject()
        for (i in 0 until c.columnCount) {
            val name = c.getColumnName(i)
            if (name in skip || c.isNull(i)) continue
            when (c.getType(i)) {
                android.database.Cursor.FIELD_TYPE_INTEGER -> o.put(name, c.getLong(i))
                android.database.Cursor.FIELD_TYPE_FLOAT -> o.put(name, c.getDouble(i))
                android.database.Cursor.FIELD_TYPE_STRING -> o.put(name, c.getString(i))
                else -> Unit
            }
        }
        return o
    }

    suspend fun import(source: Uri): ImportReport = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(source) ?: throw BackupException(BackupException.Reason.UNREADABLE)
        val bytes = try {
            HttpClient.readLimited(input, AppConfig.MAX_IMPORT_BYTES.toInt())
        } catch (_: Exception) {
            throw BackupException(BackupException.Reason.TOO_LARGE)
        }
        val root = try {
            JSONObject(String(bytes, Charsets.UTF_8))
        } catch (_: Exception) {
            throw BackupException(BackupException.Reason.CORRUPT)
        }
        if (root.str("app") != "OmniChat") throw BackupException(BackupException.Reason.NOT_OMNICHAT)
        val version = root.intOrNull("schemaVersion") ?: throw BackupException(BackupException.Reason.CORRUPT)
        if (version > AppConfig.BACKUP_SCHEMA_VERSION) throw BackupException(BackupException.Reason.NEWER_VERSION)

        db.write(T_PERSONAS, T_MEMORIES, T_CUSTOM_PROVIDERS, T_CONVERSATIONS, T_MESSAGES) { d -> applyImport(d, root) }
    }

    private fun applyImport(d: SQLiteDatabase, root: JSONObject): ImportReport {
        var conversations = 0
        var messages = 0
        var personas = 0
        var memories = 0
        var providers = 0
        var skipped = 0
        val now = System.currentTimeMillis()

        fun exists(table: String, col: String, value: String) =
            d.rawQuery("SELECT 1 FROM $table WHERE $col = ? LIMIT 1", arrayOf(value)).use { it.moveToFirst() }

        root.arr("personas")?.forEachObject { p ->
            val uuid = p.str("uuid") ?: return@forEachObject
            val name = p.str("name") ?: return@forEachObject
            if (exists("personas", "uuid", uuid)) { skipped++; return@forEachObject }
            d.insertOrThrow(T_PERSONAS, null, ContentValues().apply {
                put("uuid", uuid); put("name", name.take(200)); put("emoji", p.str("emoji").orEmpty().take(16))
                put("system_prompt", p.str("system_prompt").orEmpty())
                p.str("provider_id")?.let { put("provider_id", it) }; p.str("model_id")?.let { put("model_id", it) }
                if (p.has("temperature") && !p.isNull("temperature")) put("temperature", p.optDouble("temperature"))
                put("web_search", if (p.boolOr("web_search", false)) 1 else 0)
                put("sort_order", p.intOrNull("sort_order") ?: 0)
                put("created_at", p.longOrNull("created_at") ?: now); put("updated_at", p.longOrNull("updated_at") ?: now)
            })
            personas++
        }

        root.arr("memories")?.forEachObject { m ->
            val uuid = m.str("uuid") ?: return@forEachObject
            val content = m.str("content") ?: return@forEachObject
            if (exists("memories", "uuid", uuid)) { skipped++; return@forEachObject }
            d.insertOrThrow(T_MEMORIES, null, ContentValues().apply {
                put("uuid", uuid); put("content", content.take(2000)); put("source", m.str("source") ?: "manual")
                m.str("conversation_uuid")?.let { put("conversation_uuid", it) }
                put("created_at", m.longOrNull("created_at") ?: now); put("updated_at", m.longOrNull("updated_at") ?: now)
            })
            memories++
        }

        root.arr("customProviders")?.forEachObject { p ->
            val id = p.str("id") ?: return@forEachObject
            val url = p.str("base_url") ?: return@forEachObject
            if (!id.startsWith("custom-") || exists("custom_providers", "id", id)) { skipped++; return@forEachObject }
            if (com.vislupus.omnichat.net.EndpointPolicy.validate(url) !is com.vislupus.omnichat.net.EndpointPolicy.Result.Ok) { skipped++; return@forEachObject }
            d.insertOrThrow(T_CUSTOM_PROVIDERS, null, ContentValues().apply {
                put("id", id); put("name", (p.str("name") ?: id).take(100)); put("base_url", url); put("created_at", p.longOrNull("created_at") ?: now)
            })
            providers++
        }

        root.arr("conversations")?.forEachObject { c ->
            val uuid = c.str("uuid") ?: return@forEachObject
            if (exists("conversations", "uuid", uuid)) { skipped++; return@forEachObject }
            val personaId = c.str("persona_uuid")?.let { pu ->
                d.rawQuery("SELECT id FROM personas WHERE uuid = ?", arrayOf(pu)).use { if (it.moveToFirst()) it.getLong(0) else null }
            }
            val convId = d.insertOrThrow(T_CONVERSATIONS, null, ContentValues().apply {
                put("uuid", uuid); put("title", (c.str("title") ?: "…").take(300)); put("mode", c.str("mode") ?: "chat")
                c.str("provider_id")?.let { put("provider_id", it) }; c.str("model_id")?.let { put("model_id", it) }
                c.str("compare_models")?.let { put("compare_models", it) }; c.str("system_prompt")?.let { put("system_prompt", it) }
                personaId?.let { put("persona_id", it) }
                if (c.has("temperature") && !c.isNull("temperature")) put("temperature", c.optDouble("temperature"))
                put("web_search", if (c.boolOr("web_search", false)) 1 else 0)
                put("use_memory", if (c.boolOr("use_memory", true)) 1 else 0)
                put("pinned", if (c.boolOr("pinned", false)) 1 else 0)
                com.vislupus.omnichat.llm.ThinkingLevel.of(c.str("thinking"))
                    .takeIf { it != com.vislupus.omnichat.llm.ThinkingLevel.AUTO }?.let { put("thinking", it.name) }
                put("created_at", c.longOrNull("created_at") ?: now); put("updated_at", c.longOrNull("updated_at") ?: now)
            })
            conversations++
            c.arr("messages")?.forEachObject { m ->
                val mu = m.str("uuid") ?: return@forEachObject
                if (exists("messages", "uuid", mu)) { skipped++; return@forEachObject }
                val status = m.str("status")?.takeIf { it in setOf("done", "stopped", "error") } ?: "done"
                d.insertOrThrow(T_MESSAGES, null, ContentValues().apply {
                    put("uuid", mu); put("conversation_id", convId)
                    put("role", if (m.str("role") == "assistant") "assistant" else "user")
                    put("content", m.str("content").orEmpty())
                    m.str("provider_id")?.let { put("provider_id", it) }; m.str("model_id")?.let { put("model_id", it) }
                    put("status", status); m.str("error")?.let { put("error", it) }; m.str("citations")?.let { put("citations", it) }
                    m.intOrNull("input_tokens")?.let { put("input_tokens", it) }; m.intOrNull("output_tokens")?.let { put("output_tokens", it) }
                    m.longOrNull("duration_ms")?.takeIf { it >= 0 }?.let { put("duration_ms", it) }
                    put("created_at", m.longOrNull("created_at") ?: now)
                })
                messages++
            }
        }
        return ImportReport(conversations, messages, personas, memories, providers, skipped)
    }
}
