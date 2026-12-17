package dk.rhea.callerid

import android.content.Context
import android.content.Intent
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small on-device log (what the app did and what the server answered), plus crash reports.
 * Phone numbers are masked before they are written. It only leaves the phone when the user
 * taps "Send log", which opens their own mail app.
 */
object AppLog {
    private const val FILE = "app_log.txt"
    private const val MAX_BYTES = 128_000
    private val numberRe = Regex("""\+?\d[\d ]{5,}\d""")
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)

    /** +4520301234 -> +4520****** : enough to tell calls apart by country/series, not to identify. */
    fun mask(s: String): String = numberRe.replace(s) { m ->
        val digits = m.value
        digits.take(5) + "*".repeat((digits.length - 5).coerceAtLeast(0))
    }

    @Synchronized
    fun i(ctx: Context, tag: String, msg: String) = write(ctx, "I", tag, msg)

    @Synchronized
    fun w(ctx: Context, tag: String, msg: String) = write(ctx, "W", tag, msg)

    private fun write(ctx: Context, level: String, tag: String, msg: String) {
        runCatching {
            val f = File(ctx.filesDir, FILE)
            f.appendText("${fmt.format(Date())} [$level] $tag: ${mask(msg)}\n")
            if (f.length() > MAX_BYTES) {
                val keep = f.readText().takeLast(MAX_BYTES / 2)
                f.writeText(keep.substringAfter('\n'))
            }
        }
    }

    fun crash(ctx: Context, t: Thread, e: Throwable) {
        val sb = StringBuilder("CRASH in ${t.name}: $e\n")
        e.stackTrace.take(30).forEach { sb.append("  at ").append(it).append('\n') }
        var cause = e.cause
        var depth = 0
        while (cause != null && depth++ < 3) {
            sb.append("Caused by: ").append(cause).append('\n')
            cause.stackTrace.take(10).forEach { sb.append("  at ").append(it).append('\n') }
            cause = cause.cause
        }
        write(ctx, "E", "crash", sb.toString())
    }

    fun read(ctx: Context): String = runCatching { File(ctx.filesDir, FILE).readText() }.getOrDefault("")

    fun clear(ctx: Context) {
        File(ctx.filesDir, FILE).delete()
    }

    /** Mail intent to the developer with device info and the log in the body. The user sends it. */
    fun sendIntent(ctx: Context): Intent {
        val header = buildString {
            append("${ctx.getString(R.string.app_name)} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            append(if (BuildConfig.DEBUG) " debug\n" else "\n")
            append("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}\n")
            append("Language: ${Locale.getDefault().toLanguageTag()}\n\n")
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "message/rfc822"
            putExtra(Intent.EXTRA_EMAIL, arrayOf(AppLinks.SUPPORT_EMAIL))
            putExtra(Intent.EXTRA_SUBJECT, "${ctx.getString(R.string.app_name)} log ${BuildConfig.VERSION_NAME}")
            putExtra(Intent.EXTRA_TEXT, header + read(ctx).takeLast(60_000).ifEmpty { "(empty log)" })
        }
        return Intent.createChooser(send, ctx.getString(R.string.send_log))
    }
}
