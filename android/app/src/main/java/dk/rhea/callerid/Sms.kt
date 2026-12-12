package dk.rhea.callerid

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * "Spørg hvem det er": opens the phone's default SMS app with the number and a ready text.
 * ACTION_SENDTO needs no SMS permission; the user presses send themselves.
 */
object Sms {
    fun defaultText(ctx: Context): String = ctx.getString(R.string.sms_default)

    fun text(ctx: Context) = Api.prefs(ctx).getString("sms_text", null)?.takeIf { it.isNotBlank() } ?: defaultText(ctx)

    fun askIntent(ctx: Context, number: String): Intent =
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number)))
            .putExtra("sms_body", text(ctx))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
