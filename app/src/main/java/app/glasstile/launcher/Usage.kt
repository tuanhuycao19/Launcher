package app.glasstile.launcher

import org.json.JSONObject
import kotlin.math.pow

/** How often apps are opened from this launcher. A launch counts half as much after a week. */
class Usage(private val scores: Map<String, Pair<Double, Long>>) {
    private fun score(key: String, now: Long): Double {
        val (s, at) = scores[key] ?: return 0.0
        return s * 0.5.pow((now - at).coerceAtLeast(0) / WEEK)
    }

    fun opened(key: String, now: Long) = Usage(scores + (key to (score(key, now) + 1 to now)))

    /** When an app was last opened, or null. */
    fun last(key: String): Long? = scores[key]?.second

    fun top(now: Long): List<String> = scores.keys.sortedByDescending { score(it, now) }

    fun encode(): String = JSONObject().apply {
        // Keep the file small: only the most used matter.
        for (k in top(System.currentTimeMillis()).take(40)) {
            put(k, JSONObject().put("s", scores[k]!!.first).put("t", scores[k]!!.second))
        }
    }.toString()

    companion object {
        private const val WEEK = 7 * 24 * 3600_000.0
        fun decode(s: String?): Usage = runCatching {
            val o = JSONObject(s!!)
            Usage(o.keys().asSequence().associateWith { k -> o.getJSONObject(k).let { it.getDouble("s") to it.getLong("t") } })
        }.getOrDefault(Usage(emptyMap()))
    }
}
