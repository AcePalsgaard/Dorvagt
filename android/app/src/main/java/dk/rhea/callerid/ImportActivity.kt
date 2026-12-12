package dk.rhea.callerid

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * Import a list of numbers to block: pasted text, a picked file (TXT/CSV/VCF) or "share to CallerID".
 * Android's own block list (BlockedNumberContract) is readable only by the default phone/SMS app,
 * so it cannot be read from here.
 */
class ImportActivity : BaseActivity() {

    private lateinit var input: EditText
    private lateinit var found: TextView
    private lateinit var go: TextView
    private lateinit var result: TextView
    private var numbers: List<String> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page(getString(R.string.import_title)) { col ->
            col.addView(text(getString(R.string.import_intro), 14f, c(R.color.text_2)).apply {
                setPadding(px(4), px(8), px(4), 0)
            })
            val card = card()
            card.addView(secondaryButton(getString(R.string.import_pick), c(R.color.accent)) { pick() })
            input = field("", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE).apply {
                minLines = 6
                gravity = Gravity.TOP or Gravity.START
                typeface = Typeface.MONOSPACE
                hint = "+45 12 34 56 78\n20304050, 0046701234567"
                setHintTextColor(c(R.color.text_lo))
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                    override fun afterTextChanged(s: Editable?) = parse()
                })
            }
            card.addView(input, lp(top = 10))
            found = text(getString(R.string.import_none), 14f, c(R.color.text_2))
            card.addView(found, lp(top = 10))
            go = primaryButton("") { doImport() }.apply { visibility = View.GONE }
            card.addView(go, lp(top = 10))
            result = text("", 14f, c(R.color.text)).apply { visibility = View.GONE }
            card.addView(result, lp(top = 10))
            col.addView(card, lp(top = 12))

            col.addView(text(getString(R.string.import_system_note), 13f, c(R.color.text_lo)).apply {
                setPadding(px(4), px(14), px(4), 0)
            })
        }
        handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND) return
        i.getStringExtra(Intent.EXTRA_TEXT)?.let { input.setText(it); return }
        @Suppress("DEPRECATION")
        (i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { load(it) }
    }

    private fun pick() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/*", "text/csv", "text/x-vcard", "text/vcard"))
        }
        @Suppress("DEPRECATION")
        startActivityForResult(i, PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK && resultCode == RESULT_OK) data?.data?.let { load(it) }
    }

    private fun load(uri: Uri) {
        val txt = runCatching {
            contentResolver.openInputStream(uri)?.use { it.readBytes().take(MAX_BYTES).toByteArray().decodeToString() }
        }.getOrNull()
        if (txt == null) {
            found.text = getString(R.string.error_fmt, uri.lastPathSegment ?: "?")
            return
        }
        input.setText(txt)
    }

    private fun parse() {
        numbers = extract(input.text.toString())
        if (numbers.isEmpty()) {
            found.text = getString(R.string.import_none)
            go.visibility = View.GONE
        } else {
            found.text = getString(R.string.import_found, numbers.size)
            go.text = getString(R.string.import_do, numbers.size)
            go.visibility = View.VISIBLE
        }
    }

    private fun doImport() {
        val list = numbers
        go.visibility = View.GONE
        result.visibility = View.VISIBLE
        result.setTextColor(c(R.color.text_2))
        result.text = getString(R.string.import_busy)
        thread {
            val msg = try {
                val (added, skipped) = Api.blockBulk(this, list)
                AppLog.i(this, "import", "blocked $added, skipped $skipped")
                getString(R.string.import_done, added, skipped) to c(R.color.ok)
            } catch (e: Exception) {
                AppLog.w(this, "import", "failed: $e")
                getString(R.string.error_fmt, e.message ?: "") to c(R.color.danger)
            }
            runOnUiThread {
                result.text = msg.first
                result.setTextColor(msg.second)
                go.visibility = View.VISIBLE
            }
        }
    }

    companion object {
        private const val PICK = 7
        private const val MAX_BYTES = 2_000_000

        /** Phone-number-looking runs: 6+ digits, optional +, with spaces, dashes, dots or brackets. */
        private val NUMBER = Regex("""\+?\(?\d[\d \-.()]{4,}\d""")

        fun extract(text: String): List<String> = NUMBER.findAll(text)
            .map { m -> (if (m.value.startsWith("+")) "+" else "") + m.value.filter { it.isDigit() } }
            .filter { it.trimStart('+').length in 6..15 }
            .distinct()
            .toList()
    }
}
