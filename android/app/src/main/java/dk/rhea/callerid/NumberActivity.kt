package dk.rhea.callerid

import android.Manifest
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import kotlin.concurrent.thread

/** "Vis detaljer": everything we know about one number. Opened from search, history and notifications. */
class NumberActivity : BaseActivity() {

    private lateinit var body: LinearLayout
    private lateinit var number: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        number = intent.getStringExtra("number") ?: run { finish(); return }
        page(getString(R.string.details_title)) { col -> body = col }
        load()
    }

    private fun load(note: String? = null) {
        body.removeAllViews()
        body.addView(text(getString(R.string.looking_up), 14f, c(R.color.text_2)), lp(top = 16))
        val n = number
        thread {
            val r: Any = try { Api.lookup(this, n, 5000, src = "manual") } catch (e: Exception) { e }
            val contact = Contacts.name(this, n)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                when (r) {
                    is Verdict -> show(r, contact, note)
                    else -> { body.removeAllViews(); body.addView(text(getString(R.string.error_fmt, (r as Exception).message ?: ""), 14f, c(R.color.danger)), lp(top = 16)) }
                }
            }
        }
    }

    private fun list(action: String) {
        thread {
            try { Api.addToList(this, action, number) } catch (_: Exception) {}
            runOnUiThread { load(getString(if (action == "block") R.string.blocked else R.string.allowed)) }
        }
    }

    private fun show(v: Verdict, contact: String?, note: String?) {
        body.removeAllViews()
        val (fg, bg) = when (v.verdict) {
            "spam" -> R.color.danger to R.color.danger_dim
            "suspicious" -> R.color.warn to R.color.warn_dim
            "safe" -> R.color.ok to R.color.ok_dim
            else -> R.color.text_2 to R.color.section
        }
        val shown = Texts.pretty(v.e164) ?: number
        val name = contact ?: v.operator
        val card = card()
        card.addView(text(name ?: shown, 22f, c(R.color.text), bold = true))
        if (name != null) card.addView(text(shown, 16f, c(R.color.text_2)).apply { typeface = Typeface.MONOSPACE })
        card.addView(text(Texts.verdict(this, v.verdict), 13f, c(fg), bold = true).apply {
            background = round(c(bg), 99f)
            setPadding(px(12), px(5), px(12), px(5))
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = px(10) })
        note?.let { card.addView(text(it, 13f, c(R.color.text_2)), lp(top = 8)) }
        body.addView(card, lp(top = 8))

        val det = card()
        fun kv(k: String, s: String?) = kvRow(det, k, s)
        kv(getString(R.string.kv_name), contact)
        kv(getString(R.string.kv_type), Texts.type(this, v.numberType))
        kv(getString(R.string.kv_operator), v.operator)
        kv(getString(R.string.kv_assessment), Texts.reason(this, v.reason))
        kv(getString(R.string.kv_seen), Texts.history(this, v))
        body.addView(det, lp(top = 12))

        val row = LinearLayout(this)
        row.addView(secondaryButton(getString(R.string.block), c(R.color.danger)) { list("block") },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = px(5) })
        row.addView(secondaryButton(getString(R.string.allow), c(R.color.ok)) { list("allow") },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = px(5) })
        body.addView(row, lp(top = 14))
        body.addView(secondaryButton(getString(R.string.ask_sms), c(R.color.accent)) {
            startActivity(Sms.askIntent(this, v.e164 ?: number))
        }, lp(top = 10))
        if (!Contacts.allowed(this)) {
            body.addView(secondaryButton(getString(R.string.contacts_enable), c(R.color.accent)) {
                requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 7)
            }, lp(top = 10))
            body.addView(text(getString(R.string.contacts_note), 12f, c(R.color.text_lo)), lp(top = 6))
        }
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        if (code == 7) load()
    }

    companion object {
        fun open(ctx: android.content.Context, number: String) =
            ctx.startActivity(Intent(ctx, NumberActivity::class.java).putExtra("number", number))
    }
}
