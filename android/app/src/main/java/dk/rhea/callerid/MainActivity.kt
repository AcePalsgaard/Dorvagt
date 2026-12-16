package dk.rhea.callerid

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.concurrent.thread

/** Status and manual lookup with block/allow. Settings, Konto and Om live in the app bar menu. */
class MainActivity : BaseActivity() {

    override val isRoot = true

    private lateinit var statusDot: View
    private lateinit var statusTitle: TextView
    private lateinit var statusSub: TextView
    private lateinit var activateBtn: TextView
    private lateinit var numberField: EditText
    private lateinit var result: LinearLayout
    private var health: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page(getString(R.string.app_name)) { col -> build(col) }
        if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private fun build(col: LinearLayout) {
        // Status card
        val status = card()
        val statusRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        statusDot = View(this).apply { background = round(c(R.color.text_lo), 99f) }
        statusRow.addView(statusDot, LinearLayout.LayoutParams(px(10), px(10)).apply { rightMargin = px(12) })
        statusTitle = text("", 17f, c(R.color.text), bold = true)
        statusRow.addView(statusTitle)
        status.addView(statusRow)
        statusSub = text("", 13f, c(R.color.text_2)).apply { setPadding(px(22), px(4), 0, 0) }
        status.addView(statusSub)
        activateBtn = primaryButton(getString(R.string.activate)) { requestRole() }
        status.addView(activateBtn, lp(top = 14))
        col.addView(status, lp(top = 8))

        val other = card()
        other.addView(text(getString(R.string.cf_sub), 14f, c(R.color.text_2)))
        other.addView(secondaryButton(getString(R.string.cf_btn), c(R.color.accent)) {
            startActivity(Intent(this, ConflictsActivity::class.java))
        }, lp(top = 12))
        col.addView(other, lp(top = 12))

        // What the app does: illustration, two lines, and the walkthrough.
        val what = card()
        val whatRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        whatRow.addView(ImageView(this).apply { setImageResource(R.drawable.ill_doorman) },
            LinearLayout.LayoutParams(px(64), px(64)).apply { rightMargin = px(14) })
        val whatText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        whatText.addView(text(getString(R.string.what_title), 16f, c(R.color.text), bold = true))
        whatText.addView(text(getString(R.string.what_body), 14f, c(R.color.text_2)), lp(top = 4))
        whatRow.addView(whatText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        what.addView(whatRow)
        what.addView(secondaryButton(getString(R.string.sim_title), c(R.color.accent)) {
            startActivity(Intent(this, SimulateActivity::class.java))
        }, lp(top = 12))
        what.addView(secondaryButton(getString(R.string.how_btn), c(R.color.accent)) {
            startActivity(Intent(this, HowActivity::class.java))
        }, lp(top = 14))
        col.addView(what, lp(top = 12))

        // Lookup
        col.addView(sectionLabel(getString(R.string.lookup_section)))
        val lookup = card()
        numberField = EditText(this).apply {
            hint = "+45 12 34 56 78"
            inputType = InputType.TYPE_CLASS_PHONE
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(c(R.color.text))
            setHintTextColor(c(R.color.text_lo))
            background = box(c(R.color.section), c(R.color.border))
            setPadding(px(14), px(12), px(14), px(12))
            intent.getStringExtra("number")?.let { setText(it) }
            setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_SEARCH) { run("lookup"); true } else false }
        }
        lookup.addView(numberField, lp())
        lookup.addView(primaryButton(getString(R.string.lookup_btn)) { run("lookup") }, lp(top = 10))
        result = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        lookup.addView(result, lp(top = 4))
        col.addView(lookup)

        col.addView(sectionLabel(getString(R.string.history_title)))
        val hist = card()
        hist.addView(text(getString(R.string.history_sub), 14f, c(R.color.text_2)))
        hist.addView(secondaryButton(getString(R.string.history_btn), c(R.color.accent)) {
            startActivity(Intent(this, HistoryActivity::class.java))
        }, lp(top = 12))
        col.addView(hist)
    }

    override fun onResume() {
        super.onResume()
        showRoleState()
        checkHealth()
        Conflicts.report(this)
    }

    // ---- status ----

    private fun roleManager() = getSystemService(RoleManager::class.java)

    private fun showRoleState() {
        val held = roleManager().isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        statusTitle.text = getString(if (held) R.string.status_active else R.string.status_inactive)
        statusDot.background = round(c(if (held) R.color.ok else R.color.warn), 99f)
        activateBtn.visibility = if (held) View.GONE else View.VISIBLE
        statusSub.text = if (held) health ?: getString(R.string.status_checking)
                         else getString(R.string.status_choose)
    }

    private fun checkHealth() {
        thread {
            val msg = try {
                val h = Api.health(this)
                val upd = h.updated?.let {
                    runCatching {
                        OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.systemDefault())
                            .format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
                    }.getOrNull()
                }
                val auth = try {
                    Api.session(this); null
                } catch (e: Exception) {
                    getString(R.string.status_not_approved)
                }
                auth ?: (getString(R.string.status_connected, host()) + (upd?.let { getString(R.string.status_register, it) } ?: ""))
            } catch (e: Exception) {
                getString(R.string.status_unreachable, host())
            }
            runOnUiThread { health = msg; showRoleState() }
        }
    }

    private fun host() = Api.baseUrl(this).substringAfter("://")

    private fun requestRole() {
        startActivityForResult(roleManager().createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), 2)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 2) showRoleState()
    }

    // ---- lookup ----

    private fun run(action: String) {
        val n = numberField.text.toString().trim()
        if (n.isEmpty()) return
        result.removeAllViews()
        result.visibility = View.VISIBLE
        result.addView(text(getString(R.string.looking_up), 14f, c(R.color.text_2)), lp(top = 14))
        thread {
            val r: Any = try {
                when (action) {
                    "lookup" -> Api.lookup(this, n, 5000, src = "manual")
                    else -> { Api.addToList(this, action, n); action }
                }
            } catch (e: Exception) {
                e
            }
            runOnUiThread {
                when (r) {
                    is Verdict -> showVerdict(r, n)
                    is Exception -> showNote(getString(R.string.error_fmt, r.message ?: ""), c(R.color.danger))
                    "block" -> { run("lookup"); toastLine(getString(R.string.blocked)) }
                    else -> { run("lookup"); toastLine(getString(R.string.allowed)) }
                }
            }
        }
    }

    private var pendingNote: String? = null
    private fun toastLine(s: String) { pendingNote = s }

    private fun showNote(s: String, color: Int) {
        result.removeAllViews()
        result.addView(text(s, 14f, color), lp(top = 14))
    }

    private fun showVerdict(v: Verdict, input: String) {
        result.removeAllViews()
        val (fg, bg) = when (v.verdict) {
            "spam" -> R.color.danger to R.color.danger_dim
            "suspicious" -> R.color.warn to R.color.warn_dim
            "safe" -> R.color.ok to R.color.ok_dim
            else -> R.color.text_2 to R.color.section
        }
        result.addView(divider())
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(Texts.pretty(v.e164) ?: input, 20f, c(R.color.text)).apply { typeface = Typeface.MONOSPACE },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(text(Texts.verdict(this, v.verdict), 13f, c(fg), bold = true).apply {
            background = round(c(bg), 99f)
            setPadding(px(12), px(5), px(12), px(5))
        })
        result.addView(head)
        pendingNote?.let { result.addView(text(it, 13f, c(R.color.text_2)), lp(top = 4)); pendingNote = null }

        (Contacts.name(this, input) ?: v.operator)?.let { result.addView(text(it, 16f, c(R.color.text_2)), lp(top = 4)) }
        kv(getString(R.string.kv_type), Texts.type(this, v.numberType))
        kv(getString(R.string.kv_operator), v.operator)
        kv(getString(R.string.kv_assessment), Texts.reason(this, v.reason))
        kv(getString(R.string.kv_seen), Texts.history(this, v))

        val row = LinearLayout(this)
        row.addView(secondaryButton(getString(R.string.block), c(R.color.danger)) { run("block") },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = px(5) })
        row.addView(secondaryButton(getString(R.string.allow), c(R.color.ok)) { run("allow") },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = px(5) })
        result.addView(row, lp(top = 14))
        result.addView(secondaryButton(getString(R.string.details_btn), c(R.color.accent)) {
            NumberActivity.open(this, v.e164 ?: input)
        }, lp(top = 10))
        result.addView(secondaryButton(getString(R.string.ask_sms), c(R.color.accent)) {
            startActivity(Sms.askIntent(this, v.e164 ?: input))
        }, lp(top = 10))
    }

    private fun kv(k: String, v: String?) = kvRow(result, k, v)
}
