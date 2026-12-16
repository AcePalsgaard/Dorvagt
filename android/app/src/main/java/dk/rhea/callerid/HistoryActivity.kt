package dk.rhea.callerid

import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import kotlin.concurrent.thread

import android.content.Context
import org.json.JSONArray

internal object ScreenedCalls {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("screened_calls", Context.MODE_PRIVATE)

    @Synchronized fun read(ctx: Context): JSONArray =
        runCatching { JSONArray(prefs(ctx).getString("recent", "[]") ?: "[]") }.getOrElse { JSONArray() }

    @Synchronized fun add(ctx: Context, number: String, verdict: String) {
        val old = read(ctx)
        val rows = JSONArray().put(JSONArray().put(number).put(System.currentTimeMillis()).put(verdict))
        for (i in 0 until minOf(old.length(), 99)) rows.put(old.get(i))
        prefs(ctx).edit().putString("recent", rows.toString()).apply()
    }

    @Synchronized fun clear(ctx: Context) = prefs(ctx).edit().clear().apply()
}

class HistoryActivity : BaseActivity() {

    private data class Entry(val number: String, var name: String?, var count: Int, var last: Long, val verdict: String)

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
        loadLog()
    }

    private fun loadLog() {
        content.removeAllViews()
        content.addView(text(getString(R.string.looking_up), 14f, c(R.color.text_2)), lp(top = 16))
        thread {
            val map = LinkedHashMap<String, Entry>()
            val rows = ScreenedCalls.read(this)
            for (i in 0 until rows.length()) {
                val row = rows.optJSONArray(i) ?: continue
                val num = row.optString(0)
                if (num.isBlank()) continue
                map.getOrPut(num) { Entry(num, null, 0, row.optLong(1), row.optString(2)) }.count++
            }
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
        content.addView(secondaryButton(getString(R.string.history_clear), c(R.color.danger)) {
            ScreenedCalls.clear(this)
            entries = emptyList()
            render()
        }, lp(top = 8))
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
            val kind = Texts.verdict(this, e.verdict)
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
