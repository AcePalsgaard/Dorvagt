package dk.rhea.callerid

import android.content.Intent
import android.net.Uri
import android.os.Bundle

/** Om: version, privacy policy, terms, data source and open-source licences. */
class AboutActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page(getString(R.string.menu_about)) { col ->
            val app = card()
            app.addView(android.widget.ImageView(this).apply {
                setImageResource(R.mipmap.ic_launcher)
            }, android.widget.LinearLayout.LayoutParams(px(88), px(88)).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL
            })
            app.addView(text(getString(R.string.app_name), 20f, c(R.color.text), bold = true).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL
            }, lp(top = 8))
            app.addView(text(getString(R.string.tagline), 14f, c(R.color.text_2)).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL
            })
            kvRow(app, getString(R.string.about_version), "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            // 7 taps on the card unlock developer options (Simulér opkald) in release builds.
            var taps = 0
            app.setOnClickListener {
                if (++taps == 7 && !Api.devMode(this)) {
                    Api.prefs(this).edit().putBoolean("dev_mode", true).apply()
                    android.widget.Toast.makeText(this, R.string.dev_on, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            kvRow(app, getString(R.string.about_developer), "Christian Münster, rhea.dk")
            kvRow(app, getString(R.string.about_contact), AppLinks.SUPPORT_EMAIL)
            app.addView(secondaryButton(getString(R.string.how_btn), c(R.color.accent)) {
                startActivity(Intent(this, HowActivity::class.java))
            }, lp(top = 14))
            col.addView(app, lp(top = 8))

            val credit = card()
            credit.addView(text(getString(R.string.about_credit_title), 16f, c(R.color.text), bold = true))
            credit.addView(text(getString(R.string.about_credit_body), 14f, c(R.color.text)), lp(top = 6))
            credit.addView(text("♥ " + getString(R.string.about_credit_thanks), 14f, c(R.color.text), bold = true), lp(top = 8))
            credit.addView(secondaryButton(getString(R.string.about_credit_btn), c(R.color.accent)) {
                open(AppLinks.REGISTER_URL)
            }, lp(top = 12))
            col.addView(credit, lp(top = 12))

            val source = card()
            source.addView(text(getString(R.string.about_source_title), 16f, c(R.color.text), bold = true))
            source.addView(text(getString(R.string.about_source_body), 14f, c(R.color.text)), lp(top = 6))
            source.addView(secondaryButton(getString(R.string.about_source_btn), c(R.color.accent)) {
                open(AppLinks.SOURCE_URL)
            }, lp(top = 12))
            col.addView(source, lp(top = 12))

            col.addView(sectionLabel(getString(R.string.about_legal)))
            val legal = card()
            legal.addView(linkRow(getString(R.string.privacy), "rhea.dk/privacy-policy_callerid") {
                open(AppLinks.PRIVACY_POLICY_URL)
            })
            legal.addView(divider())
            legal.addView(linkRow(getString(R.string.terms), "rhea.dk/terms_callerid") {
                open(AppLinks.TERMS_URL)
            })
            legal.addView(divider())
            legal.addView(linkRow(getString(R.string.about_website), "rhea.dk/apps/dormand") {
                open(AppLinks.WEBSITE_URL)
            })
            legal.addView(divider())
            legal.addView(linkRow(getString(R.string.register_name), getString(R.string.register_sub)) {
                open(AppLinks.REGISTER_URL)
            })
            col.addView(legal)

            col.addView(sectionLabel(getString(R.string.licenses)))
            val lic = card()
            listOf(
                Triple("Google Play Integrity", R.string.lic_play, "https://developer.android.com/guide/playcore/license"),
                Triple(getString(R.string.lic_kotlin), null, "https://www.apache.org/licenses/LICENSE-2.0"),
            ).forEachIndexed { i, (name, sub, url) ->
                if (i > 0) lic.addView(divider())
                lic.addView(linkRow(name, sub?.let { getString(it) } ?: "Apache License 2.0") { open(url) })
            }
            col.addView(lic)

            col.addView(sectionLabel(getString(R.string.help_title)))
            val help = card()
            help.addView(text(getString(R.string.help_body), 14f, c(R.color.text)))
            help.addView(secondaryButton(getString(R.string.send_log), c(R.color.accent)) {
                runCatching { startActivity(AppLog.sendIntent(this)) }
            }, lp(top = 14))
            col.addView(help)

            col.addView(text(getString(R.string.disclaimer), 12f, c(R.color.text_lo)).apply {
                setPadding(px(4), px(16), px(4), 0)
            })
        }
    }

    private fun open(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }
}
