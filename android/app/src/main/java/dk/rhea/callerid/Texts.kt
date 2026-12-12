package dk.rhea.callerid

import android.content.Context

/** Labels for the API's English codes and reasons, in the phone's language (res/values*). */
object Texts {
    fun verdict(ctx: Context, v: String) = ctx.getString(when (v) {
        "spam" -> R.string.verdict_spam
        "suspicious" -> R.string.verdict_suspicious
        "safe" -> R.string.verdict_safe
        else -> R.string.verdict_unknown
    })

    fun type(ctx: Context, t: String?): String? = when (t) {
        "mobile" -> ctx.getString(R.string.type_mobile)
        "fixed_line" -> ctx.getString(R.string.type_fixed)
        "fixed_line_or_mobile" -> ctx.getString(R.string.type_fixed_mobile)
        "service" -> ctx.getString(R.string.type_service)
        "m2m" -> ctx.getString(R.string.type_m2m)
        null, "unknown" -> null
        else -> t
    }

    fun reason(ctx: Context, r: String?): String? {
        if (r == null) return null
        return when {
            r == "Danish series is assigned" -> ctx.getString(R.string.r_assigned)
            r == "test number" -> ctx.getString(R.string.r_test)
            r == "foreign number" -> ctx.getString(R.string.r_foreign)
            r == "invalid Danish number" -> ctx.getString(R.string.r_invalid)
            r == "on allowlist" -> ctx.getString(R.string.r_allow)
            r == "on blocklist" -> ctx.getString(R.string.r_block)
            r == "could not parse number" -> ctx.getString(R.string.r_parse)
            r == "series not in Nummerregister" -> ctx.getString(R.string.r_not_in_reg)
            r.startsWith("high-risk country code") -> ctx.getString(R.string.r_high_risk, r.substringAfterLast(' '))
            r.startsWith("Danish series not assigned") ->
                ctx.getString(R.string.r_unassigned, r.substringAfter('(').substringBefore(')'))
            r.startsWith("called ") -> Regex("""called (\d+)x in 1 h / (\d+)x in 24 h""").find(r)
                ?.let { ctx.getString(R.string.r_burst, it.groupValues[1], it.groupValues[2]) } ?: r
            else -> r
        }
    }

    fun history(ctx: Context, v: Verdict): String = when {
        v.calls == 0 || v.assessment == "first call" -> ctx.getString(R.string.h_first)
        v.assessment == "burst" -> ctx.getString(R.string.h_burst)
        v.assessment == "earlier spam" -> ctx.getString(R.string.h_spam)
        v.calls == 1 -> ctx.getString(R.string.h_one)
        else -> ctx.resources.getQuantityString(R.plurals.h_calls_days, v.days, v.calls, v.days)
    }

    /** +4570121212 -> +45 70 12 12 12 */
    fun pretty(e164: String?): String? {
        if (e164 == null) return null
        if (e164.startsWith("+45") && e164.length == 11) {
            val n = e164.substring(3)
            return "+45 " + n.chunked(2).joinToString(" ")
        }
        return e164
    }
}
