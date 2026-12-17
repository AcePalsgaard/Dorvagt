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
    private lateinit var master: Switch
    private lateinit var unsaved: Switch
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
        statusRow.addView(statusTitle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val prefs = Api.prefs(this)
        master = Switch(this).apply {
            minHeight = px(48)
            contentDescription = getString(R.string.filter_master)
            isChecked = prefs.getBoolean(ScreeningService.ENABLED, true)
            setOnCheckedChangeListener { _, on ->
                prefs.edit().putBoolean(ScreeningService.ENABLED, on).apply()
                showRoleState()
            }
        }

        status.addView(statusRow)
        statusSub = text("", 13f, c(R.color.text_2)).apply { setPadding(px(22), px(4), 0, 0) }
        status.addView(statusSub)
        activateBtn = primaryButton(getString(R.string.activate)) { requestRole() }
        status.addView(activateBtn, lp(top = 14))
        status.addView(divider())
        unsaved = Switch(this).apply {
            contentDescription = getString(R.string.block_unsaved)
            setTextColor(c(R.color.text))
            minHeight = px(48)
            switchPadding = px(12)
            isChecked = prefs.getBoolean(ScreeningService.BLOCK_UNSAVED, false)
            setOnClickListener {
                if (!isChecked) {
                    prefs.edit().putBoolean(ScreeningService.BLOCK_UNSAVED, false).apply()
                } else {
                    isChecked = false
                    android.app.AlertDialog.Builder(this@MainActivity)
                        .setTitle(R.string.block_unsaved)
                        .setMessage(R.string.unsaved_warning)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.block) { _, _ ->
                            prefs.edit().putBoolean(ScreeningService.BLOCK_UNSAVED, true).apply()
                            isChecked = true
                        }.show()
                }
            }
        }
        val controls = LinearLayout(this)
        fun control(icon: Int, label: Int, action: View) {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                tooltipText = getString(label)
                background = round(c(R.color.section), 14f)
                setPadding(0, px(10), 0, 0)
                addView(android.widget.ImageView(context).apply {
                    setImageResource(icon)
                    setOnClickListener { if (action.isEnabled) action.performClick() }
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    tooltipText = getString(label)
                }, LinearLayout.LayoutParams(px(44), px(44)))
                action.tooltipText = getString(label)
                addView(action, LinearLayout.LayoutParams(WRAP_CONTENT, px(48)))
            }
            controls.addView(tile, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                setMargins(px(3), 0, px(3), 0)
            })
        }
        control(R.drawable.ic_call_power, R.string.filter_master, master)
        control(R.drawable.ic_call_stranger, R.string.block_unsaved, unsaved)
        control(R.drawable.ic_call_hidden, R.string.hidden_settings, android.widget.ImageButton(this).apply {
            setImageResource(R.drawable.ic_call_external)
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            minimumWidth = px(48)
            contentDescription = getString(R.string.hidden_settings)
            setOnClickListener {
                val pkg = getSystemService(android.telecom.TelecomManager::class.java).defaultDialerPackage
                if (!Conflicts.openDialer(this@MainActivity, pkg)) startActivity(Intent(this@MainActivity, ConflictsActivity::class.java))
            }
        })
        status.addView(controls, lp())
        col.addView(status, lp(top = 8))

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

        col.addView(secondaryButton(getString(R.string.history_btn), c(R.color.accent)) {
            startActivity(Intent(this, HistoryActivity::class.java))
        }, lp(top = 12))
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
        unsaved.isEnabled = master.isChecked
        unsaved.alpha = if (master.isChecked) 1f else 0.45f
        if (!master.isChecked) {
            statusTitle.text = getString(R.string.filter_paused)
            statusDot.background = round(c(R.color.text_lo), 99f)
            statusSub.visibility = View.GONE
            activateBtn.visibility = View.GONE
            return
        }
        statusSub.visibility = View.VISIBLE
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
