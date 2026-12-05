package com.vislupus.omnichat.data.repo

import android.content.ContentValues
import com.vislupus.omnichat.config.AppConfig
import android.database.Cursor
import com.vislupus.omnichat.data.db.OmniDatabase
import com.vislupus.omnichat.data.db.OmniDatabase.Companion.T_CUSTOM_PROVIDERS
import com.vislupus.omnichat.data.db.OmniDatabase.Companion.T_IMAGES
import com.vislupus.omnichat.data.db.OmniDatabase.Companion.T_MEMORIES
import com.vislupus.omnichat.data.db.OmniDatabase.Companion.T_MODEL_CACHE
import com.vislupus.omnichat.data.db.OmniDatabase.Companion.T_PERSONAS
import com.vislupus.omnichat.data.db.bool
import com.vislupus.omnichat.data.db.doubleOrNull
import com.vislupus.omnichat.data.db.intOrNull
import com.vislupus.omnichat.data.db.long
import com.vislupus.omnichat.data.db.longOrNull
import com.vislupus.omnichat.data.db.mapAll
import com.vislupus.omnichat.data.db.putBool
import com.vislupus.omnichat.data.db.putOrNull
import com.vislupus.omnichat.data.db.str
import com.vislupus.omnichat.data.db.strReq
import com.vislupus.omnichat.data.files.FileStore
import com.vislupus.omnichat.data.model.CachedModel
import com.vislupus.omnichat.data.model.CustomProvider
import com.vislupus.omnichat.data.model.GeneratedImage
import com.vislupus.omnichat.data.model.MemoryItem
import com.vislupus.omnichat.data.model.MemorySource
import com.vislupus.omnichat.data.model.Persona
import com.vislupus.omnichat.llm.ModelKind
import com.vislupus.omnichat.llm.ModelRef
import com.vislupus.omnichat.llm.RemoteModel
import kotlinx.coroutines.flow.Flow
import java.util.UUID

// =====================================================================================
// Personas
// =====================================================================================

data class PersonaDraft(
    val name: String,
    val emoji: String,
    val systemPrompt: String,
    val model: ModelRef?,
    val temperature: Double?,
    val webSearch: Boolean,
)

class PersonaRepository(private val db: OmniDatabase) {

    fun observeAll(): Flow<List<Persona>> = db.observe(T_PERSONAS) { d ->
        d.rawQuery("SELECT * FROM personas ORDER BY sort_order, name COLLATE NOCASE", null).mapAll(::toPersona)
    }

    suspend fun get(id: Long): Persona? = db.read { d ->
        d.rawQuery("SELECT * FROM personas WHERE id = ?", arrayOf(id.toString())).mapAll(::toPersona).firstOrNull()
    }

    suspend fun count(): Int = db.read { d -> d.rawQuery("SELECT COUNT(*) FROM personas", null).use { if (it.moveToFirst()) it.getInt(0) else 0 } }

    suspend fun save(id: Long?, draft: PersonaDraft): Long = db.write(T_PERSONAS) { d ->
        val now = System.currentTimeMillis()
        val v = ContentValues().apply {
            put("name", draft.name.trim())
            put("emoji", draft.emoji.trim())
            put("system_prompt", draft.systemPrompt.trim())
            putOrNull("provider_id", draft.model?.providerId)
            putOrNull("model_id", draft.model?.modelId)
            putOrNull("temperature", draft.temperature)
            putBool("web_search", draft.webSearch)
            put("updated_at", now)
        }
        if (id == null) {
            v.put("uuid", UUID.randomUUID().toString())
            v.put("created_at", now)
            val maxOrder = d.rawQuery("SELECT COALESCE(MAX(sort_order), 0) FROM personas", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            v.put("sort_order", maxOrder + 1)
            d.insertOrThrow(T_PERSONAS, null, v)
        } else {
            d.update(T_PERSONAS, v, "id = ?", arrayOf(id.toString()))
            id
        }
    }

    suspend fun delete(id: Long) = db.write(T_PERSONAS) { d -> d.delete(T_PERSONAS, "id = ?", arrayOf(id.toString())) }

    suspend fun insertSeeds(seeds: List<PersonaDraft>) {
        for (s in seeds) save(null, s)
    }

    private fun toPersona(c: Cursor): Persona {
        val p = c.str("provider_id")
        val m = c.str("model_id")
        return Persona(
            id = c.long("id"),
            uuid = c.strReq("uuid"),
            name = c.strReq("name"),
            emoji = c.str("emoji").orEmpty(),
            systemPrompt = c.strReq("system_prompt"),
            model = if (p != null && m != null) ModelRef(p, m) else null,
            temperature = c.doubleOrNull("temperature"),
            webSearch = c.bool("web_search"),
            sortOrder = c.intOrNull("sort_order") ?: 0,
            createdAt = c.long("created_at"),
            updatedAt = c.long("updated_at"),
        )
    }
}

// =====================================================================================
// Memory ("what the assistant knows about me")
// =====================================================================================

class MemoryRepository(private val db: OmniDatabase) {

    fun observeAll(): Flow<List<MemoryItem>> = db.observe(T_MEMORIES) { d ->
        d.rawQuery("SELECT * FROM memories ORDER BY created_at DESC, id DESC", null).mapAll(::toItem)
    }

    suspend fun all(): List<MemoryItem> = db.read { d ->
        d.rawQuery("SELECT * FROM memories ORDER BY created_at ASC, id ASC", null).mapAll(::toItem)
    }

    suspend fun add(content: String, source: MemorySource, conversationUuid: String?): Long? {
        val text = content.trim()
        if (text.isEmpty()) return null
        return db.write(T_MEMORIES) { d ->
            val exists = d.rawQuery("SELECT 1 FROM memories WHERE lower(content) = lower(?) LIMIT 1", arrayOf(text)).use { it.moveToFirst() }
            if (exists) return@write null
            val now = System.currentTimeMillis()
            d.insertOrThrow(T_MEMORIES, null, ContentValues().apply {
                put("uuid", UUID.randomUUID().toString())
                put("content", text)
                put("source", source.dbValue)
                putOrNull("conversation_uuid", conversationUuid)
                put("created_at", now)
                put("updated_at", now)
            })
        }
    }

    suspend fun update(id: Long, content: String) = db.write(T_MEMORIES) { d ->
        d.update(T_MEMORIES, ContentValues().apply {
            put("content", content.trim())
            put("updated_at", System.currentTimeMillis())
        }, "id = ?", arrayOf(id.toString()))
    }

    suspend fun delete(id: Long) = db.write(T_MEMORIES) { d -> d.delete(T_MEMORIES, "id = ?", arrayOf(id.toString())) }

    suspend fun clear() = db.write(T_MEMORIES) { d -> d.delete(T_MEMORIES, null, null) }

    private fun toItem(c: Cursor) = MemoryItem(
        id = c.long("id"),
        uuid = c.strReq("uuid"),
        content = c.strReq("content"),
        source = MemorySource.of(c.str("source")),
        conversationUuid = c.str("conversation_uuid"),
        createdAt = c.long("created_at"),
        updatedAt = c.long("updated_at"),
    )
}

// =====================================================================================
// Custom providers + model cache
// =====================================================================================

class ModelCatalogRepository(private val db: OmniDatabase) {

    fun observeCustomProviders(): Flow<List<CustomProvider>> = db.observe(T_CUSTOM_PROVIDERS) { d ->
        d.rawQuery("SELECT * FROM custom_providers ORDER BY created_at", null).mapAll(::toCustom)
    }

    suspend fun customProviders(): List<CustomProvider> = db.read { d ->
        d.rawQuery("SELECT * FROM custom_providers ORDER BY created_at", null).mapAll(::toCustom)
    }

    suspend fun saveCustomProvider(id: String?, name: String, baseUrl: String): String = db.write(T_CUSTOM_PROVIDERS) { d ->
        val pid = id ?: ("custom-" + UUID.randomUUID().toString().substring(0, 8))
        val v = ContentValues().apply {
            put("id", pid)
            put("name", name.trim())
            put("base_url", baseUrl.trim().trimEnd('/'))
        }
        if (id == null) {
            v.put("created_at", System.currentTimeMillis())
            d.insertOrThrow(T_CUSTOM_PROVIDERS, null, v)
        } else {
            d.update(T_CUSTOM_PROVIDERS, v, "id = ?", arrayOf(pid))
        }
        pid
    }

    suspend fun deleteCustomProvider(id: String) = db.write(T_CUSTOM_PROVIDERS, T_MODEL_CACHE) { d ->
        d.delete(T_MODEL_CACHE, "provider_id = ?", arrayOf(id))
        d.delete(T_CUSTOM_PROVIDERS, "id = ?", arrayOf(id))
    }

    fun observeModels(): Flow<List<CachedModel>> = db.observe(T_MODEL_CACHE) { d ->
        d.rawQuery("SELECT * FROM model_cache", null).mapAll(::toModel)
    }

    suspend fun models(providerId: String): List<CachedModel> = db.read { d ->
        d.rawQuery("SELECT * FROM model_cache WHERE provider_id = ?", arrayOf(providerId)).mapAll(::toModel)
    }

    /** Replaces the fetched list while keeping favorites and manually added ids. */
    suspend fun replaceFetched(providerId: String, models: List<RemoteModel>) = db.write(T_MODEL_CACHE) { d ->
        val favorites = d.rawQuery("SELECT model_id FROM model_cache WHERE provider_id = ? AND favorite = 1", arrayOf(providerId))
            .mapAll { it.strReq("model_id") }.toSet()
        d.delete(T_MODEL_CACHE, "provider_id = ? AND manual = 0", arrayOf(providerId))
        val now = System.currentTimeMillis()
        for (m in models) {
            d.insertWithOnConflict(T_MODEL_CACHE, null, ContentValues().apply {
                put("provider_id", providerId)
                put("model_id", m.id)
                put("display_name", m.displayName)
                putOrNull("created", m.created)
                put("kind", m.kind.name)
                putBool("favorite", m.id in favorites)
                putBool("manual", false)
                put("fetched_at", now)
            }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
        }
        // Favorites the provider no longer lists stay visible as manual entries.
        for (fav in favorites) {
            if (models.none { it.id == fav }) {
                d.insertWithOnConflict(T_MODEL_CACHE, null, ContentValues().apply {
                    put("provider_id", providerId); put("model_id", fav); put("display_name", fav)
                    put("kind", ModelKind.CHAT.name); putBool("favorite", true); putBool("manual", true); put("fetched_at", now)
                }, android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE)
            }
        }
    }

    suspend fun addManualModel(providerId: String, modelId: String, kind: ModelKind = ModelKind.CHAT) = db.write(T_MODEL_CACHE) { d ->
        d.insertWithOnConflict(T_MODEL_CACHE, null, ContentValues().apply {
            put("provider_id", providerId); put("model_id", modelId.trim()); put("display_name", modelId.trim())
            put("kind", kind.name); putBool("favorite", true); putBool("manual", true); put("fetched_at", System.currentTimeMillis())
        }, android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE)
    }

    /** @return false when adding would exceed [AppConfig.MAX_FAVORITE_MODELS] (nothing is changed). */
    suspend fun setFavorite(providerId: String, modelId: String, favorite: Boolean): Boolean = db.write(T_MODEL_CACHE) { d ->
        if (favorite) {
            val count = d.rawQuery(
                "SELECT COUNT(*) FROM model_cache WHERE favorite = 1 AND NOT (provider_id = ? AND model_id = ?)",
                arrayOf(providerId, modelId),
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            if (count >= AppConfig.MAX_FAVORITE_MODELS) return@write false
        }
        d.update(T_MODEL_CACHE, ContentValues().apply { putBool("favorite", favorite) },
            "provider_id = ? AND model_id = ?", arrayOf(providerId, modelId))
        true
    }

    suspend fun clearProvider(providerId: String) = db.write(T_MODEL_CACHE) { d ->
        d.delete(T_MODEL_CACHE, "provider_id = ? AND manual = 0", arrayOf(providerId))
    }

    private fun toCustom(c: Cursor) = CustomProvider(c.strReq("id"), c.strReq("name"), c.strReq("base_url"), c.long("created_at"))

    private fun toModel(c: Cursor) = CachedModel(
        providerId = c.strReq("provider_id"),
        modelId = c.strReq("model_id"),
        displayName = c.strReq("display_name"),
        created = c.longOrNull("created"),
        kind = runCatching { ModelKind.valueOf(c.strReq("kind")) }.getOrDefault(ModelKind.CHAT),
        favorite = c.bool("favorite"),
        manual = c.bool("manual"),
    )
}

// =====================================================================================
// Generated images
// =====================================================================================

class ImageRepository(private val db: OmniDatabase, private val files: FileStore) {

    fun observeAll(): Flow<List<GeneratedImage>> = db.observe(T_IMAGES) { d ->
        d.rawQuery("SELECT * FROM generated_images ORDER BY created_at DESC, id DESC", null).mapAll(::toImage)
    }

    suspend fun insert(model: ModelRef, prompt: String, relPath: String, mime: String, width: Int?, height: Int?): Long =
        db.write(T_IMAGES) { d ->
            d.insertOrThrow(T_IMAGES, null, ContentValues().apply {
                put("uuid", UUID.randomUUID().toString())
                put("provider_id", model.providerId)
                put("model_id", model.modelId)
                put("prompt", prompt)
                put("rel_path", relPath)
                put("mime_type", mime)
                putOrNull("width", width)
                putOrNull("height", height)
                put("created_at", System.currentTimeMillis())
            })
        }

    suspend fun delete(id: Long) {
        val path = db.write(T_IMAGES) { d ->
            val p = d.rawQuery("SELECT rel_path FROM generated_images WHERE id = ?", arrayOf(id.toString())).mapAll { it.strReq("rel_path") }
            d.delete(T_IMAGES, "id = ?", arrayOf(id.toString()))
            p
        }
        files.delete(path)
    }

    private fun toImage(c: Cursor) = GeneratedImage(
        id = c.long("id"),
        uuid = c.strReq("uuid"),
        model = ModelRef(c.strReq("provider_id"), c.strReq("model_id")),
        prompt = c.strReq("prompt"),
        relPath = c.strReq("rel_path"),
        mimeType = c.strReq("mime_type"),
        width = c.intOrNull("width"),
        height = c.intOrNull("height"),
        createdAt = c.long("created_at"),
    )
}
