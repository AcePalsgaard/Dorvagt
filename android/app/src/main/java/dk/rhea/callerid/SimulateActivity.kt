package dk.rhea.callerid

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * "Simulér opkald": the same lookup and notification as ScreeningService, without a real call.
 * Test numbers (+45 00 00 00 01-04) use local fixtures.
 * Other numbers are looked up with src=manual, so they don't count as calls.
 */
class SimulateActivity : BaseActivity() {

    private lateinit var result: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page(getString(R.string.sim_title)) { col ->
            col.addView(text(getString(R.string.sim_intro), 14f, c(R.color.text_2)).apply {
                setPadding(px(4), px(8), px(4), 0)
            })
            col.addView(sectionLabel(getString(R.string.sim_test_numbers)))
            val tests = card()
            TEST.chunked(2).forEachIndexed { i, pair ->
                val row = LinearLayout(this)
                pair.forEachIndexed { j, (num, verdict, color) ->
                    row.addView(secondaryButton(Texts.verdict(this, verdict), c(color)) { simulate(num) },
                        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                            if (j == 0) rightMargin = px(5) else leftMargin = px(5)
                        })
                }
                tests.addView(row, lp(top = if (i == 0) 0 else 10))
            }
            col.addView(tests)

            col.addView(sectionLabel(getString(R.string.sim_other)))
            val other = card()
            val field = field("", InputType.TYPE_CLASS_PHONE).apply { hint = "+45 12 34 56 78" }
            other.addView(field)
            other.addView(primaryButton(getString(R.string.sim_run)) {
                field.text.toString().trim().takeIf { it.isNotEmpty() }?.let { simulate(it) }
            }, lp(top = 10))
            col.addView(other)

            result = text("", 15f, c(R.color.text), bold = true).apply {
                visibility = View.GONE
                setPadding(px(4), px(16), px(4), 0)
            }
            col.addView(result, 3)
        }
    }

    private fun simulate(number: String) {
        result.visibility = View.VISIBLE
        result.setTextColor(c(R.color.text_2))
        result.text = getString(R.string.looking_up)
        thread {
            val sample = TEST.firstOrNull { it.first == number }
            val v = if (sample != null) {
                Verdict(sample.second, number, null, null, null)
            } else try {
                Api.lookup(this, number, 5000, src = "manual")
            } catch (e: Exception) {
                AppLog.w(this, "simulate", "lookup failed: $e")
                null
            }
            if (sample == null) AppLog.i(this, "simulate", "$number -> ${v?.verdict ?: "api-error"}")
            val (msg, color) = when (v?.verdict) {
                null -> R.string.sim_failed to R.color.text_2
                "spam" -> (if (Api.rejectSpam(this)) R.string.sim_rejected else R.string.sim_silenced) to R.color.danger
                "suspicious" -> R.string.sim_warned to R.color.warn
                else -> R.string.sim_rings to R.color.ok
            }
            if (v != null && v.verdict in setOf("spam", "suspicious")) ScreeningService.notify(this, number, v)
            runOnUiThread {
                result.text = if (sample == null) getString(msg) else "$number · ${getString(msg)}"
                result.setTextColor(c(color))
            }
        }
    }

    companion object {
        private val TEST = listOf(
            Triple("+4500000001", "spam", R.color.danger),
            Triple("+4500000002", "suspicious", R.color.warn),
            Triple("+4500000003", "safe", R.color.ok),
            Triple("+4500000004", "unknown", R.color.text_2),
        )
    }
}
