package dk.rhea.callerid

import android.os.Build
import android.os.Bundle
import android.widget.LinearLayout
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.concurrent.thread

/**
 * Konto: there is no login. The app proves it is a genuine Google Play install
 * (Play Integrity) and gets a 24 h session; this page shows that state.
 */
class AccountActivity : BaseActivity() {

    private lateinit var state: LinearLayout
    private lateinit var deleteResult: android.widget.TextView

    private fun confirmDelete() {
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.del_btn)
            .setMessage(R.string.del_confirm)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.del_yes) { _, _ -> doDelete() }
            .show()
    }

    private fun doDelete() {
        deleteResult.setTextColor(c(R.color.text_2))
        deleteResult.text = getString(R.string.del_working)
        thread {
            val n = try { Api.deleteMyData(this) } catch (e: Exception) { null }
            runOnUiThread {
                if (n == null) {
                    deleteResult.setTextColor(c(R.color.danger))
                    deleteResult.text = getString(R.string.del_failed)
                } else {
                    Api.wipeLocal(this)
                    deleteResult.setTextColor(c(R.color.ok))
                    deleteResult.text = getString(R.string.del_done, n)
                    show(null)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page(getString(R.string.menu_account)) { col ->
            col.addView(text(getString(R.string.account_intro),
                14f, c(R.color.text_2)).apply { setPadding(px(4), px(8), 0, 0) })

            col.addView(sectionLabel(getString(R.string.approval)))
            val card = card()
            state = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            card.addView(state)
            card.addView(primaryButton(getString(R.string.approve_again)) { verify() }, lp(top = 14))
            col.addView(card)

            col.addView(sectionLabel(getString(R.string.data)))
            val data = card()
            data.addView(text(getString(R.string.data_body), 14f, c(R.color.text)))
            data.addView(secondaryButton(getString(R.string.forget), c(R.color.text_2)) {
                Api.clearSession(this); show(null)
            }, lp(top = 14))
            data.addView(divider())
            data.addView(text(getString(R.string.del_body), 14f, c(R.color.text)), lp(top = 12))
            data.addView(text(getString(R.string.del_limits), 13f, c(R.color.text_lo)), lp(top = 8))
            deleteResult = text("", 14f, c(R.color.text_2))
            data.addView(secondaryButton(getString(R.string.del_btn), c(R.color.danger)) { confirmDelete() }, lp(top = 14))
            data.addView(deleteResult, lp(top = 10))
            col.addView(data)
        }
        show(null)
    }

    private fun installSource(): String {
        val src = runCatching {
            if (Build.VERSION.SDK_INT >= 30) packageManager.getInstallSourceInfo(packageName).installingPackageName
            else @Suppress("DEPRECATION") packageManager.getInstallerPackageName(packageName)
        }.getOrNull()
        return when (src) {
            "com.android.vending" -> "Google Play"
            null -> getString(R.string.installed_manually)
            else -> src
        }
    }

    private fun show(error: String?) {
        state.removeAllViews()
        val p = Api.prefs(this)
        val exp = p.getLong("session_exp", 0)
        val valid = p.getString("session", null) != null && exp > System.currentTimeMillis() / 1000
        val kind = p.getString("session_kind", null)
        kvRow(state, getString(R.string.installation), installSource())
        kvRow(state, getString(R.string.build), if (BuildConfig.DEBUG) "Debug" else "Release")
        kvRow(state, getString(R.string.status),
            when {
                valid && kind == "debug" -> getString(R.string.approved_debug)
                valid && kind == "playlow" -> getString(R.string.approved_playlow)
                valid -> getString(R.string.approved_play)
                else -> getString(R.string.not_approved)
            },
            c(if (valid) R.color.ok else R.color.warn))
        if (valid) kvRow(state, getString(R.string.valid_until), Instant.ofEpochSecond(exp).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)))
        error?.let { kvRow(state, getString(R.string.error), it, c(R.color.danger)) }
    }

    private fun verify() {
        state.removeAllViews()
        state.addView(text(getString(R.string.approving), 14f, c(R.color.text_2)))
        thread {
            val err = try {
                Api.session(this, force = true); null
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            }
            runOnUiThread { show(err) }
        }
    }
}
