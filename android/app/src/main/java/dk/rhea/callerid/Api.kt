package dk.rhea.callerid

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.StandardIntegrityManager.PrepareIntegrityTokenRequest
import com.google.android.play.core.integrity.StandardIntegrityManager.StandardIntegrityTokenProvider
import com.google.android.play.core.integrity.StandardIntegrityManager.StandardIntegrityTokenRequest
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Verdict(
    val verdict: String,
    val e164: String?,
    val numberType: String?,
    val operator: String?,
    val reason: String?,
    val calls: Int = 0,
    val days: Int = 0,
    val assessment: String? = null,
)

data class Health(val seriesCount: Int, val updated: String?)

object Api {
    private const val PREFS = "callerid"

    fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    /** Saved URL, but old LAN/Tailscale IP addresses fall back to the public default. */
    fun baseUrl(ctx: Context): String {
        val u = prefs(ctx).getString("url", null)?.trim()?.trimEnd('/')
        return if (u.isNullOrEmpty() || Regex("""^https?://\d+\.\d+\.\d+\.\d+""").containsMatchIn(u))
            BuildConfig.DEFAULT_URL else u
    }
    /** Debug builds only: key traded for a session, skipping Play Integrity. */
    fun debugKey(ctx: Context): String =
        if (!BuildConfig.DEBUG) "" else prefs(ctx).getString("debug_key", null)?.takeIf { it.isNotBlank() }
            ?: BuildConfig.DEBUG_KEY

    // ---- session (Play Integrity -> /auth/session -> Bearer token) ----

    @Volatile private var provider: StandardIntegrityTokenProvider? = null

    private fun integrityProvider(ctx: Context, timeoutMs: Long): StandardIntegrityTokenProvider {
        provider?.let { return it }
        if (BuildConfig.CLOUD_PROJECT_NUMBER == 0L) error(ctx.getString(R.string.integrity_not_setup))
        val p = Tasks.await(
            IntegrityManagerFactory.createStandard(ctx.applicationContext).prepareIntegrityToken(
                PrepareIntegrityTokenRequest.builder()
                    .setCloudProjectNumber(BuildConfig.CLOUD_PROJECT_NUMBER).build()),
            timeoutMs, TimeUnit.MILLISECONDS)
        provider = p
        return p
    }

    private fun post(ctx: Context, path: String, body: JSONObject, timeoutMs: Int,
                     headers: Map<String, String> = emptyMap()): JSONObject {
        val conn = URL("${baseUrl(ctx)}$path").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            if (conn.responseCode != 200) {
                val msg = conn.errorStream?.bufferedReader()?.readText()
                    ?.let { runCatching { JSONObject(it).optString("detail") }.getOrNull() }
                error("HTTP ${conn.responseCode}" + (msg?.let { ": $it" } ?: ""))
            }
            return JSONObject(conn.inputStream.bufferedReader().readText())
        } finally {
            conn.disconnect()
        }
    }

    /** Random per-install id; the server hashes it and keeps this installation's block/allow lists under it. */
    private fun installationId(ctx: Context): String {
        val p = prefs(ctx)
        return p.getString("installation", null) ?: java.util.UUID.randomUUID().toString().also {
            p.edit().putString("installation", it).apply()
        }
    }

    /** Valid session token, fetching a new one if it is missing or about to expire. */
    @Synchronized
    fun session(ctx: Context, timeoutMs: Int = 10000, force: Boolean = false): String {
        val p = prefs(ctx)
        val now = System.currentTimeMillis() / 1000
        val cur = p.getString("session", null)
        if (!force && cur != null && p.getLong("session_exp", 0) - now > 300) return cur
        val dk = debugKey(ctx)
        val j = if (dk.isNotEmpty()) {
            post(ctx, "/auth/session", JSONObject().put("installation", installationId(ctx)), timeoutMs, mapOf("X-Debug-Key" to dk))
        } else {
            val nonce = post(ctx, "/auth/nonce", JSONObject(), timeoutMs).getString("nonce")
            val token = Tasks.await(
                integrityProvider(ctx, timeoutMs.toLong()).request(
                    StandardIntegrityTokenRequest.builder().setRequestHash(nonce).build()),
                timeoutMs.toLong(), TimeUnit.MILLISECONDS).token()
            post(ctx, "/auth/session", JSONObject().put("nonce", nonce).put("token", token).put("installation", installationId(ctx)), timeoutMs)
        }
        val s = j.getString("session")
        AppLog.i(ctx, "auth", "new session: ${j.optString("kind")}")
        p.edit().putString("session", s).putLong("session_exp", j.getLong("expires"))
            .putString("session_kind", j.optString("kind")).remove("auth_error").apply()
        return s
    }

    fun clearSession(ctx: Context) {
        prefs(ctx).edit().remove("session").remove("session_exp").remove("session_kind").apply()
    }

    /** Session shortly before expiry: refresh in the background so call screening never waits. */
    fun warmUp(ctx: Context) {
        val left = prefs(ctx).getLong("session_exp", 0) - System.currentTimeMillis() / 1000
        if (left > 6 * 3600) return
        Thread {
            runCatching { session(ctx) }
            runCatching { if (debugKey(ctx).isEmpty()) integrityProvider(ctx, 10000) }
        }.start()
    }

    /** Run an authed request; on 401 get a fresh session and retry once. */
    private fun <T> authed(ctx: Context, timeoutMs: Int, block: (String) -> Pair<Int, T?>): T {
        val (code, v) = block(session(ctx, timeoutMs))
        if (code == 200) return v!!
        if (code != 401) error("HTTP $code")
        clearSession(ctx)
        val (code2, v2) = block(session(ctx, timeoutMs, force = true))
        if (code2 != 200) error("HTTP $code2")
        return v2!!
    }
    fun rejectSpam(ctx: Context) = prefs(ctx).getBoolean("reject_spam", true)
    /** Debug builds, or unlocked by tapping the version 7 times on the About page. */
    fun devMode(ctx: Context) = BuildConfig.DEBUG || prefs(ctx).getBoolean("dev_mode", false)

    /** Blocking call; run off the main thread. Throws on network/HTTP errors. */
    fun lookup(ctx: Context, number: String, timeoutMs: Int = 3000, src: String = "call"): Verdict {
        val enc = URLEncoder.encode(number, "UTF-8").replace("+", "%20")
        return authed(ctx, timeoutMs) { session ->
        val conn = URL("${baseUrl(ctx)}/lookup/$enc?src=$src").openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.setRequestProperty("Authorization", "Bearer $session")
        try {
            if (conn.responseCode != 200) return@authed conn.responseCode to null
            val j = JSONObject(conn.inputStream.bufferedReader().readText())
            val reasons = j.optJSONArray("reasons")
            val h = j.optJSONObject("history")
            200 to Verdict(
                verdict = j.optString("verdict", "unknown"),
                e164 = j.optString("e164").takeIf { it.isNotEmpty() && it != "null" },
                numberType = j.optString("number_type").takeIf { it.isNotEmpty() && it != "null" },
                operator = j.optString("operator").takeIf { it.isNotEmpty() && it != "null" },
                reason = if (reasons != null && reasons.length() > 0) reasons.getString(0) else null,
                calls = h?.optInt("calls") ?: 0,
                days = h?.optInt("days_seen") ?: 0,
                assessment = h?.optString("assessment")?.takeIf { it.isNotEmpty() && it != "null" },
            )
        } finally {
            conn.disconnect()
        }
        }
    }

    /** GET /health (no key needed). */
    fun health(ctx: Context): Health {
        val conn = URL("${baseUrl(ctx)}/health").openConnection() as HttpURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 5000
        try {
            if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
            val j = JSONObject(conn.inputStream.bufferedReader().readText())
            return Health(j.optString("register_series").toIntOrNull() ?: 0,
                j.optString("register_updated").takeIf { it.isNotEmpty() && it != "null" })
        } finally {
            conn.disconnect()
        }
    }

    /** POST /block/bulk: import a list. Returns (added, skipped). */
    fun blockBulk(ctx: Context, numbers: List<String>): Pair<Int, Int> {
        var added = 0
        var skipped = 0
        numbers.chunked(500).forEach { chunk ->
            val j = authed(ctx, 15000) { session ->
                val conn = URL("${baseUrl(ctx)}/block/bulk").openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 15000
                conn.readTimeout = 15000
                conn.doOutput = true
                conn.setRequestProperty("Authorization", "Bearer $session")
                conn.setRequestProperty("Content-Type", "application/json")
                try {
                    val body = JSONObject().put("numbers", org.json.JSONArray(chunk)).put("note", "import")
                    conn.outputStream.use { it.write(body.toString().toByteArray()) }
                    if (conn.responseCode != 200) return@authed conn.responseCode to null
                    200 to JSONObject(conn.inputStream.bufferedReader().readText())
                } finally {
                    conn.disconnect()
                }
            }
            added += j.optInt("added")
            skipped += j.optInt("skipped")
        }
        return added to skipped
    }

    /** POST /block or /allow. */
    fun addToList(ctx: Context, list: String, number: String) {
        authed(ctx, 5000) { session ->
            val conn = URL("${baseUrl(ctx)}/$list").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            conn.doOutput = true
            conn.setRequestProperty("Authorization", "Bearer $session")
            conn.setRequestProperty("Content-Type", "application/json")
            try {
                conn.outputStream.use { it.write(JSONObject().put("number", number).toString().toByteArray()) }
                conn.responseCode to Unit
            } finally {
                conn.disconnect()
            }
        }
    }

    /** POST JSON with the app session. */
    fun postAuthed(ctx: Context, path: String, body: JSONObject) {
        authed(ctx, 8000) { session ->
            val conn = URL("${baseUrl(ctx)}$path").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.doOutput = true
            conn.setRequestProperty("Authorization", "Bearer $session")
            conn.setRequestProperty("Content-Type", "application/json")
            try {
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                conn.responseCode to Unit
            } finally {
                conn.disconnect()
            }
        }
    }

    /** DELETE /me: removes this installation's block/allow lists on the server. Returns the number of entries removed. */
    fun deleteMyData(ctx: Context): Int = authed(ctx, 10000) { session ->
        val conn = URL("${baseUrl(ctx)}/me").openConnection() as HttpURLConnection
        conn.requestMethod = "DELETE"
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        conn.setRequestProperty("Authorization", "Bearer $session")
        try {
            if (conn.responseCode != 200) return@authed conn.responseCode to null
            val j = JSONObject(conn.inputStream.bufferedReader().readText())
            200 to (j.optInt("blocked") + j.optInt("allowed"))
        } finally {
            conn.disconnect()
        }
    }

    /** Wipe everything stored on this phone (settings, session, anonymous installation id, log). */
    fun wipeLocal(ctx: Context) {
        prefs(ctx).edit().clear().commit()
        AppLog.clear(ctx)
    }
}
