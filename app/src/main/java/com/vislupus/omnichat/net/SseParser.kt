package com.vislupus.omnichat.net

/** One Server-Sent Event. [event] is null when the stream did not name it. */
data class SseEvent(val event: String?, val data: String)

/**
 * Incremental, line-based SSE parser (https://html.spec.whatwg.org/multipage/server-sent-events.html).
 * Feed lines without their terminators; an empty line dispatches the pending event.
 * Comment lines (starting with ':') are ignored.
 */
class SseParser {
    private var eventName: String? = null
    private val data = StringBuilder()
    private var hasData = false

    fun feed(rawLine: String): SseEvent? {
        val line = rawLine.removeSuffix("\r")
        if (line.isEmpty()) return dispatch()
        if (line.startsWith(":")) return null
        val colon = line.indexOf(':')
        val field: String
        var value: String
        if (colon < 0) {
            field = line
            value = ""
        } else {
            field = line.substring(0, colon)
            value = line.substring(colon + 1)
            if (value.startsWith(" ")) value = value.substring(1)
        }
        when (field) {
            "event" -> eventName = value
            "data" -> {
                if (hasData) data.append('\n')
                data.append(value)
                hasData = true
            }
            else -> Unit // "id", "retry" and unknown fields are not needed
        }
        return null
    }

    /** Call at end of stream to flush a final event that lacked a trailing blank line. */
    fun finish(): SseEvent? = dispatch()

    private fun dispatch(): SseEvent? {
        val result = if (hasData) SseEvent(eventName, data.toString()) else null
        eventName = null
        data.setLength(0)
        hasData = false
        return result
    }
}
