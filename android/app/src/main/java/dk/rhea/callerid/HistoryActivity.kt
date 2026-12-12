package dk.rhea.callerid

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.provider.CallLog
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import kotlin.concurrent.thread

/**
 * The phone's own call history, grouped by number. Read on the device only; a number is sent to
 * the server only when the user taps it and looks it up.
 */
class HistoryActivity : BaseActivity() {

    private data class Entry(val number: String, var name: String?, var count: Int, var last: Long, var type: Int)

    private lateinit var content: LinearLayout
    private lateinit var listView: LinearLayout
    private var entries: List<Entry> = emptyList()
    private var query = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page(getString(R.string.history_title)) { col -> content = col }
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED) loadLog() else askScreen()
    }

    private fun askScreen() {
        content.removeAllViews()
        val card = card()
        card.addView(text(getString(R.string.history_ask_title), 17f, c(R.color.text), bold = true))
        card.addView(text(getString(R.string.history_ask_body), 14f, c(R.color.text_2)), lp(top = 6))
        card.addView(primaryButton(getString(R.string.history_allow)) {
            requestPermissions(arrayOf(Manifest.permission.READ_CALL_LOG), 5)
        }, lp(top = 14))
        content.addView(card, lp(top = 8))
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        if (code == 5 && r.firstOrNull() == PackageManager.PERMISSION_GRANTED) loadLog()
    }

    private fun loadLog() {
        content.removeAllViews()
        content.addView(text(getString(R.string.looking_up), 14f, c(R.color.text_2)), lp(top = 16))
        thread {
            val map = LinkedHashMap<String, Entry>()
            try {
                contentResolver.query(CallLog.Calls.CONTENT_URI,
                    arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.DATE, CallLog.Calls.TYPE),
                    null, null, CallLog.Calls.DATE + " DESC")?.use { cur ->
                    var rows = 0
                    while (cur.moveToNext() && rows++ < 500) {
                        val num = cur.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                        val e = map.getOrPut(num) { Entry(num, cur.getString(1), 0, cur.getLong(2), cur.getInt(3)) }
                        e.count++
                    }
                }
            } catch (_: Exception) {}
            val list = map.values.toList()
            list.forEach { if (it.name.isNullOrBlank()) it.name = Contacts.name(this, it.number) }
            runOnUiThread { entries = list; render() }
        }
    }

    private fun render() {
        content.removeAllViews()
        if (entries.isEmpty()) {
            content.addView(text(getString(R.string.history_empty), 14f, c(R.color.text_2)), lp(top = 16)); return
        }
        val search = EditText(this).apply {
            hint = getString(R.string.history_search)
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(c(R.color.text)); setHintTextColor(c(R.color.text_lo))
            background = box(c(R.color.section), c(R.color.border))
            setPadding(px(14), px(11), px(14), px(11))
            setText(query)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { query = s.toString(); fill() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        content.addView(search, lp(top = 8))
        listView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(listView, lp(top = 8))
        fill()
    }

    private fun fill() {
        listView.removeAllViews()
        val q = query.trim().lowercase()
        val digits = q.filter { it.isDigit() }
        val shown = entries.filter {
            q.isEmpty() || (it.name?.lowercase()?.contains(q) == true) || (digits.isNotEmpty() && it.number.filter { c -> c.isDigit() }.contains(digits))
        }
        for (e in shown) {
            val pretty = Texts.pretty(e.number) ?: e.number
            val kind = getString(when (e.type) {
                CallLog.Calls.MISSED_TYPE -> R.string.call_missed
                CallLog.Calls.OUTGOING_TYPE -> R.string.call_out
                CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE -> R.string.call_rejected
                else -> R.string.call_in
            })
            val when_ = DateUtils.getRelativeTimeSpanString(e.last, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(4), px(12), px(4), px(12))
                isClickable = true
                setOnClickListener { NumberActivity.open(this@HistoryActivity, e.number) }
            }
            row.addView(text(e.name ?: pretty, 16f, c(R.color.text)))
            if (e.name != null) row.addView(text(pretty, 14f, c(R.color.text_2)).apply { typeface = Typeface.MONOSPACE })
            row.addView(text("$kind · $when_" + if (e.count > 1) " · ×${e.count}" else "", 13f, c(R.color.text_lo)))
            listView.addView(row)
            listView.addView(divider().apply { (layoutParams as LinearLayout.LayoutParams).apply { topMargin = 0; bottomMargin = 0 } })
        }
    }
}
