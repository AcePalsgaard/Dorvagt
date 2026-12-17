package dk.rhea.callerid

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.telecom.Call
import android.telecom.CallScreeningService
import android.util.Log
import kotlin.concurrent.thread

/**
 * Asks the local callerid API before the phone rings.
 * spam -> reject (or silence, if "reject" is off); suspicious -> ring + warning notification;
 * Contacts only rejects unsaved numbers unless explicitly approved. Lookup failures ring.
 * With contacts permission, saved numbers must be excluded locally.
 */
class ScreeningService : CallScreeningService() {

    override fun onScreenCall(details: Call.Details) {
        if (details.callDirection != Call.Details.DIRECTION_INCOMING) {
            respondToCall(details, CallResponse.Builder().build())
            return
        }
        val number = details.handle?.schemeSpecificPart
        if (number.isNullOrBlank() || !Api.prefs(this).getBoolean(ENABLED, true)) {
            respondToCall(details, CallResponse.Builder().build())
            return
        }
        // Must answer within ~5 s; API timeout is 3 s.
        thread {
            if (Contacts.skipScreening(this, number)) {
                respondToCall(details, CallResponse.Builder().build())
                return@thread
            }
            val v = try {
                Api.lookup(this, number)
            } catch (e: Exception) {
                Log.w(TAG, "lookup failed: $e")
                AppLog.w(this, "screen", "lookup failed: $e")
                null
            }
            val prefs = Api.prefs(this)
            if (!prefs.getBoolean(ENABLED, true)) {
                respondToCall(details, CallResponse.Builder().build())
                return@thread
            }
            if (rejectUnsaved(prefs.getBoolean(BLOCK_UNSAVED, false), v?.verdict, v?.reason)) {
                respondToCall(details, CallResponse.Builder().setDisallowCall(true)
                    .setRejectCall(true).setSkipCallLog(false).setSkipNotification(false).build())
                return@thread
            }
            val b = CallResponse.Builder()
            when (v?.verdict) {
                "spam" -> {
                    if (Api.rejectSpam(this)) {
                        b.setDisallowCall(true).setRejectCall(true)
                            .setSkipCallLog(false).setSkipNotification(false)
                    } else {
                        b.setSilenceCall(true)
                    }
                }
            }
            Log.i(TAG, "screened -> ${v?.verdict ?: "api-error"} (${v?.reason}); " +
                "reject=${v?.verdict == "spam" && Api.rejectSpam(this)}")
            AppLog.i(this, "screen", "$number -> ${v?.verdict ?: "api-error"} (${v?.reason})" +
                if (v?.verdict == "spam") " reject=${Api.rejectSpam(this)}" else "")
            respondToCall(details, b.build())
            ScreenedCalls.add(this, number, v?.verdict ?: "unknown")
            Api.warmUp(this)
            if (v != null && v.verdict in setOf("spam", "suspicious")) notify(this, number, v)
        }
    }

    companion object {
        const val ENABLED = "screening_enabled"
        const val BLOCK_UNSAVED = "block_unsaved"
        private const val TAG = "CallerID"
        private const val CHANNEL = "screening"

        fun notify(ctx: Context, number: String, v: Verdict) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, ctx.getString(R.string.channel_name), NotificationManager.IMPORTANCE_HIGH)
            )
            val title = if (v.verdict == "spam") ctx.getString(R.string.notif_spam, v.e164 ?: number)
                        else ctx.getString(R.string.notif_suspicious, v.e164 ?: number)
            val text = listOfNotNull(Texts.reason(ctx, v.reason), v.operator, Texts.type(ctx, v.numberType)).joinToString(" · ")
            val open = PendingIntent.getActivity(
                ctx, 0,
                Intent(ctx, NumberActivity::class.java).putExtra("number", v.e164 ?: number),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = android.app.Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .addAction(android.app.Notification.Action.Builder(
                    null, ctx.getString(R.string.ask_short),
                    PendingIntent.getActivity(
                        ctx, number.hashCode(), Sms.askIntent(ctx, v.e164 ?: number),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                ).build())
                .build()
            try {
                nm.notify(number.hashCode(), n)
            } catch (e: SecurityException) {
                Log.w(TAG, "no notification permission")
            }
        }
    }
}
