package dk.rhea.callerid

import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout

/** "Sådan virker appen": four numbered steps, from the call to the SMS button. */
class HowActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page(getString(R.string.how_title)) { col ->
            val steps = listOf(
                R.string.how1_t to R.string.how1_b,
                R.string.how2_t to R.string.how2_b,
                R.string.how3_t to R.string.how3_b,
                R.string.how4_t to R.string.how4_b,
            )
            val card = card()
            steps.forEachIndexed { i, (t, b) ->
                if (i > 0) card.addView(divider())
                val row = LinearLayout(this)
                row.addView(text("${i + 1}", 15f, c(R.color.accent), bold = true).apply {
                    gravity = Gravity.CENTER
                    typeface = Typeface.MONOSPACE
                    background = round(c(R.color.accent_dim), 99f)
                }, LinearLayout.LayoutParams(px(30), px(30)).apply { rightMargin = px(14) })
                val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                body.addView(text(getString(t), 16f, c(R.color.text), bold = true))
                body.addView(text(getString(b), 14f, c(R.color.text_2)), lp(top = 4))
                row.addView(body, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                card.addView(row)
            }
            col.addView(card, lp(top = 8))
            col.addView(text(getString(R.string.how_note), 13f, c(R.color.text_2)).apply {
                setPadding(px(4), px(14), px(4), 0)
            })
        }
    }
}
