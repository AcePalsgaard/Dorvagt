package dk.rhea.callerid

import android.app.LocaleManager
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch

/** Indstillinger: spam handling, the "Spørg hvem det er" text, and the server address. */
class SettingsActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = Api.prefs(this)
        page(getString(R.string.menu_settings)) { col ->
            col.addView(sectionLabel(getString(R.string.calls_section)))
            val calls = card()
            val rejectRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            val rejectText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            rejectText.addView(text(getString(R.string.reject_spam), 16f, c(R.color.text)))
            rejectText.addView(text(getString(R.string.reject_sub), 13f, c(R.color.text_2)))
            rejectRow.addView(rejectText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            rejectRow.addView(Switch(this).apply {
                isChecked = Api.rejectSpam(this@SettingsActivity)
                setOnCheckedChangeListener { _, on -> p.edit().putBoolean("reject_spam", on).apply() }
            })
            calls.addView(rejectRow)
            col.addView(calls)

            val imp = card()
            imp.addView(linkRow(getString(R.string.import_title), getString(R.string.import_sub)) {
                startActivity(android.content.Intent(this, ImportActivity::class.java))
            })
            col.addView(imp, lp(top = 10))

            col.addView(sectionLabel(getString(R.string.sms_section)))
            val sms = card()
            sms.addView(text(getString(R.string.sms_explain),
                13f, c(R.color.text_2)))
            val smsField = field(Sms.text(this), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES).apply {
                minLines = 3
                gravity = Gravity.TOP or Gravity.START
                setOnFocusChangeListener { _, has ->
                    if (!has) p.edit().putString("sms_text", text.toString().trim()).apply()
                }
            }
            sms.addView(smsField, lp(top = 8))
            val smsRow = LinearLayout(this)
            smsRow.addView(secondaryButton(getString(R.string.save_text), c(R.color.accent)) {
                p.edit().putString("sms_text", smsField.text.toString().trim()).apply()
                smsField.clearFocus()
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = px(5) })
            smsRow.addView(secondaryButton(getString(R.string.default_text), c(R.color.text_2)) {
                p.edit().remove("sms_text").apply()
                smsField.setText(Sms.defaultText(this))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = px(5) })
            sms.addView(smsRow, lp(top = 8))
            col.addView(sms)

            // In-app language (Android 13+; older phones follow the phone's language).
            if (Build.VERSION.SDK_INT >= 33) {
                col.addView(sectionLabel(getString(R.string.lang_section)))
                val lang = card()
                val lm = getSystemService(LocaleManager::class.java)
                val current = lm.applicationLocales.takeIf { !it.isEmpty }?.get(0)?.language ?: ""
                val group = RadioGroup(this)
                listOf("" to getString(R.string.lang_system), "en" to "English", "da" to "Dansk").forEach { (tag, label) ->
                    group.addView(RadioButton(this).apply {
                        text = label
                        setTextColor(c(R.color.text))
                        id = View.generateViewId()
                        isChecked = tag == current
                        setOnClickListener {
                            lm.applicationLocales = if (tag.isEmpty()) LocaleList.getEmptyLocaleList()
                                                    else LocaleList.forLanguageTags(tag)
                        }
                    })
                }
                lang.addView(group)
                col.addView(lang)
            }

            if (Api.devMode(this)) {
                col.addView(sectionLabel(getString(R.string.dev_section)))
                val dev = card()
                dev.addView(linkRow(getString(R.string.sim_title), getString(R.string.sim_sub)) {
                    startActivity(android.content.Intent(this, SimulateActivity::class.java))
                })
                col.addView(dev)
            }

            col.addView(sectionLabel(getString(R.string.server)))
            val server = card()
            val serverValue = text(host(), 13f, c(R.color.text_2))
            val advanced = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
            val serverRow = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener { advanced.visibility = if (advanced.visibility == View.GONE) View.VISIBLE else View.GONE }
            }
            val serverText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            serverText.addView(text(getString(R.string.address), 16f, c(R.color.text)))
            serverText.addView(serverValue)
            serverRow.addView(serverText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            serverRow.addView(text(getString(R.string.edit), 14f, c(R.color.accent), bold = true))
            server.addView(serverRow)

            val url = field(Api.baseUrl(this), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
            // Release builds carry no key: they prove themselves with Play Integrity.
            val key = field(Api.debugKey(this), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
            advanced.addView(url, lp(top = 12))
            if (BuildConfig.DEBUG) {
                advanced.addView(text(getString(R.string.debug_key), 13f, c(R.color.text_2)), lp(top = 10))
                advanced.addView(key, lp(top = 4))
            }
            advanced.addView(secondaryButton(getString(R.string.save), c(R.color.accent)) {
                val e = p.edit().putString("url", url.text.toString().trim()).remove("key")
                if (BuildConfig.DEBUG) e.putString("debug_key", key.text.toString().trim())
                e.apply()
                Api.clearSession(this)
                url.setText(Api.baseUrl(this))
                serverValue.text = host()
                advanced.visibility = View.GONE
            }, lp(top = 12))
            server.addView(advanced)
            col.addView(server)
        }
    }

    private fun host() = Api.baseUrl(this).substringAfter("://")
}
