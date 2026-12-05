package com.vislupus.omnichat.net

import org.json.JSONArray
import org.json.JSONObject

// Null-safe accessors that behave identically on Android's org.json and on the
// reference org.json used by JVM unit tests (Android's optString returns "null"
// for JSON null, the reference returns the fallback).

fun JSONObject.str(name: String): String? {
    if (!has(name) || isNull(name)) return null
    val v = opt(name) ?: return null
    val s = if (v is String) v else v.toString()
    return s.ifEmpty { null }
}

fun JSONObject.intOrNull(name: String): Int? {
    if (!has(name) || isNull(name)) return null
    return when (val v = opt(name)) {
        is Number -> v.toInt()
        is String -> v.toIntOrNull()
        else -> null
    }
}

fun JSONObject.longOrNull(name: String): Long? {
    if (!has(name) || isNull(name)) return null
    return when (val v = opt(name)) {
        is Number -> v.toLong()
        is String -> v.toLongOrNull()
        else -> null
    }
}

fun JSONObject.boolOr(name: String, fallback: Boolean): Boolean {
    if (!has(name) || isNull(name)) return fallback
    return when (val v = opt(name)) {
        is Boolean -> v
        is String -> v.equals("true", ignoreCase = true)
        is Number -> v.toInt() != 0
        else -> fallback
    }
}

fun JSONObject.obj(name: String): JSONObject? = if (has(name) && !isNull(name)) optJSONObject(name) else null

fun JSONObject.arr(name: String): JSONArray? = if (has(name) && !isNull(name)) optJSONArray(name) else null

inline fun JSONArray.forEachObject(action: (JSONObject) -> Unit) {
    for (i in 0 until length()) {
        val o = optJSONObject(i) ?: continue
        action(o)
    }
}

fun JSONArray.objects(): List<JSONObject> {
    val out = ArrayList<JSONObject>(length())
    forEachObject { out += it }
    return out
}

/** Depth-first walk over every JSONObject in a JSON tree (bounded depth). */
fun walkObjects(root: Any?, depth: Int = 0, visit: (JSONObject) -> Unit) {
    if (depth > 24) return
    when (root) {
        is JSONObject -> {
            visit(root)
            val keys = root.keys()
            while (keys.hasNext()) walkObjects(root.opt(keys.next()), depth + 1, visit)
        }
        is JSONArray -> for (i in 0 until root.length()) walkObjects(root.opt(i), depth + 1, visit)
    }
}
