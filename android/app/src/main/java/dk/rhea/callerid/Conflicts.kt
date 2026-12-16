package dk.rhea.callerid

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.TelecomManager
import org.json.JSONObject

/**
 * What else on the phone may block or label calls. Android only lets us see what the manifest
 * <queries> allow (no QUERY_ALL_PACKAGES): the default dialer, a short list of known caller-ID apps,
 * and any app that offers a CallScreeningService. Whether the dialer's own spam filter is switched
 * on cannot be read by other apps, so we point the user to its settings instead.
 */
object Conflicts {
    /** Known caller-ID / blocker apps (also listed in the manifest <queries>). */
    val KNOWN = listOf("com.truecaller", "com.hiya.star", "com.callapp.contacts", "com.eyecon.global", "com.mrnumber.blocker")
    /** Dialers with a built-in spam/caller-ID filter that the user can switch off. */
    val FILTERING_DIALERS = setOf("com.google.android.dialer", "com.samsung.android.dialer", "com.truecaller")

    data class App(val pkg: String, val label: String)
    data class Result(
        val roleHeld: Boolean,
        val dialer: App?,
        val dialerHasFilter: Boolean,
        val others: List<App>,
        val unknownScreening: Int,
    )

    private fun label(pm: PackageManager, pkg: String): String? = try {
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { null }

    fun scan(ctx: Context): Result {
        val pm = ctx.packageManager
        val held = ctx.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        val dpkg = runCatching { ctx.getSystemService(TelecomManager::class.java).defaultDialerPackage }.getOrNull()
        val dialer = dpkg?.let { p -> label(pm, p)?.let { App(p, it) } }
        val others = KNOWN.filter { it != dpkg }.mapNotNull { p -> label(pm, p)?.let { App(p, it) } }.toMutableList()
        // Anything else that offers call screening (not us, not already listed).
        val svc = runCatching {
            pm.queryIntentServices(Intent("android.telecom.CallScreeningService"), 0)
        }.getOrDefault(emptyList()).map { it.serviceInfo.packageName }
            .filter { it != ctx.packageName && it != dpkg && others.none { o -> o.pkg == it } }.distinct()
        return Result(held, dialer, dpkg in FILTERING_DIALERS, others, svc.size)
    }

    // ---- where to send the user ----

    fun dialerSettings(ctx: Context) = runCatching {
        ctx.startActivity(Intent("android.telecom.action.SHOW_CALL_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

    fun appInfo(ctx: Context, pkg: String) = ctx.startActivity(
        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$pkg")))

    fun blockedNumbers(ctx: Context) = runCatching {
        ctx.startActivity(ctx.getSystemService(TelecomManager::class.java).createManageBlockedNumbersIntent())
    }.isSuccess

    // ---- opt-in anonymous report ----

    fun enabled(ctx: Context) = Api.prefs(ctx).getBoolean("share_stats", false)

    /** Sends at most once a week and only if the user switched it on. Never sends numbers or ids. */
    fun report(ctx: Context, force: Boolean = false) {
        val p = Api.prefs(ctx)
        if (!enabled(ctx)) return
        val now = System.currentTimeMillis()
        if (!force && now - p.getLong("stats_sent", 0) < 7L * 24 * 3600 * 1000) return
        Thread {
            runCatching {
                val r = scan(ctx)
                val others = (r.others.map { it.pkg } + List(if (r.unknownScreening > 0) 1 else 0) { "other" })
                val body = JSONObject()
                    .put("app_ver", BuildConfig.VERSION_NAME)
                    .put("sdk", Build.VERSION.SDK_INT)
                    .put("maker", Build.MANUFACTURER)
                    .put("dialer", r.dialer?.pkg ?: "")
                    .put("role_held", r.roleHeld)
                    .put("others", org.json.JSONArray(others))
                Api.postAuthed(ctx, "/telemetry/env", body)
                p.edit().putLong("stats_sent", now).apply()
            }
        }.start()
    }
}
