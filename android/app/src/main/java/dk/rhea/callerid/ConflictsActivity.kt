package dk.rhea.callerid

import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.Switch

/** "Anden blokering": what else may stop or label calls, and where to switch it off. */
class ConflictsActivity : BaseActivity() {

    private lateinit var body: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page(getString(R.string.cf_title)) { col -> body = col }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        body.removeAllViews()
        val r = Conflicts.scan(this)

        body.addView(text(getString(R.string.cf_intro), 14f, c(R.color.text_2)), lp(top = 4))

        // 1. Is Dørvagt the one spam app?
        body.addView(sectionLabel(getString(R.string.cf_s_screening)))
        val a = card()
        a.addView(pill(r.roleHeld), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        a.addView(text(getString(if (r.roleHeld) R.string.cf_role_yes else R.string.cf_role_no), 14f, c(R.color.text_2)), lp(top = 8))
        if (!r.roleHeld) a.addView(secondaryButton(getString(R.string.activate), c(R.color.accent)) {
            finish()
        }, lp(top = 12))
        body.addView(a)

        // 2. Dialer with its own spam filter
        body.addView(sectionLabel(getString(R.string.cf_s_dialer)))
        val d = card()
        val name = r.dialer?.label
        d.addView(text(name ?: getString(R.string.cf_dialer_unknown), 16f, c(R.color.text), bold = true))
        d.addView(text(getString(if (r.dialerHasFilter) R.string.cf_dialer_filter else R.string.cf_dialer_ok), 14f, c(R.color.text_2)), lp(top = 4))
        if (r.dialerHasFilter) {
            d.addView(text(getString(R.string.cf_dialer_howto), 13f, c(R.color.text_lo)), lp(top = 8))
            d.addView(secondaryButton(getString(R.string.cf_open_dialer), c(R.color.accent)) {
                if (!Conflicts.dialerSettings(this)) r.dialer?.let { Conflicts.appInfo(this, it.pkg) }
            }, lp(top = 12))
        }
        body.addView(d)

        // 3. Other caller-ID / blocker apps
        body.addView(sectionLabel(getString(R.string.cf_s_apps)))
        val o = card()
        if (r.others.isEmpty() && r.unknownScreening == 0) {
            o.addView(text(getString(R.string.cf_apps_none), 14f, c(R.color.text_2)))
        } else {
            o.addView(text(getString(R.string.cf_apps_some), 14f, c(R.color.text_2)))
            r.others.forEach { app ->
                o.addView(divider())
                o.addView(linkRow(app.label, getString(R.string.cf_app_sub)) { Conflicts.appInfo(this, app.pkg) })
            }
            if (r.unknownScreening > 0) {
                o.addView(divider())
                o.addView(text(resources.getQuantityString(R.plurals.cf_unknown, r.unknownScreening, r.unknownScreening), 14f, c(R.color.text_2)), lp(top = 8))
            }
        }
        body.addView(o)

        // 4. System block list
        body.addView(sectionLabel(getString(R.string.cf_s_system)))
        val s = card()
        s.addView(text(getString(R.string.cf_system_body), 14f, c(R.color.text_2)))
        s.addView(secondaryButton(getString(R.string.cf_open_blocked), c(R.color.accent)) {
            Conflicts.blockedNumbers(this)
        }, lp(top = 12))
        body.addView(s)

        body.addView(text(getString(R.string.cf_limits), 13f, c(R.color.text_lo)).apply {
            setPadding(px(4), px(14), px(4), 0)
        })

        // 5. Opt-in statistics
        body.addView(sectionLabel(getString(R.string.cf_s_stats)))
        val st = card()
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        t.addView(text(getString(R.string.cf_stats_title), 16f, c(R.color.text)))
        t.addView(text(getString(R.string.cf_stats_sub), 13f, c(R.color.text_2)))
        row.addView(t, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(Switch(this).apply {
            isChecked = Conflicts.enabled(this@ConflictsActivity)
            setOnCheckedChangeListener { _, on ->
                Api.prefs(this@ConflictsActivity).edit().putBoolean("share_stats", on).apply()
                if (on) Conflicts.report(this@ConflictsActivity, force = true)
            }
        })
        st.addView(row)
        body.addView(st)
    }

    private fun pill(ok: Boolean) = text(getString(if (ok) R.string.cf_ok else R.string.cf_attention), 13f,
        c(if (ok) R.color.ok else R.color.warn), bold = true).apply {
        background = round(c(if (ok) R.color.ok_dim else R.color.warn_dim), 99f)
        setPadding(px(12), px(5), px(12), px(5))
    }
}
