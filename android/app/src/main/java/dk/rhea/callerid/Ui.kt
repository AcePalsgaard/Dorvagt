package dk.rhea.callerid

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toolbar

/**
 * Shared look for every screen: a flat top app bar (title, back arrow on sub-pages,
 * overflow menu with Indstillinger / Konto / Om) over a scrolling column of cards.
 * Plain framework views, no AndroidX.
 */
abstract class BaseActivity : Activity() {

    protected val dp by lazy { resources.displayMetrics.density }
    protected fun px(v: Int) = (v * dp).toInt()
    protected fun c(id: Int) = getColor(id)

    /** Sub-pages show a back arrow and no overflow menu. */
    protected open val isRoot = false

    /** Build the page: a toolbar with [title] and a padded column for the content. */
    protected fun page(title: String, build: (LinearLayout) -> Unit) {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = Toolbar(this).apply {
            this.title = title
            setTitleTextColor(c(R.color.text))
            setBackgroundColor(c(R.color.bg))
            if (!isRoot) {
                setNavigationIcon(R.drawable.ic_back)
                navigationContentDescription = getString(R.string.back)
                setNavigationOnClickListener { finish() }
            }
        }
        root.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setActionBar(bar)
        // setActionBar replaces the click listener: route the arrow through onOptionsItemSelected (home).
        if (!isRoot) bar.setNavigationOnClickListener { finish() }
        root.addView(View(this).apply { setBackgroundColor(c(R.color.border)) },
            LinearLayout.LayoutParams(MATCH_PARENT, px(1).coerceAtLeast(1)))

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(8), px(20), px(32))
        }
        build(col)
        val scroll = ScrollView(this).apply { addView(col); isFillViewport = true }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        // Android 15+ draws edge to edge: pad for the status and navigation bars ourselves.
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(0, b.top, 0, b.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            }
            insets
        }
        setContentView(root)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (!isRoot) return false
        menu.add(0, MENU_SETTINGS, 0, R.string.menu_settings).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        menu.add(0, MENU_ACCOUNT, 1, R.string.menu_account)
        menu.add(0, MENU_ABOUT, 2, R.string.menu_about)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val target = when (item.itemId) {
            android.R.id.home -> { finish(); return true }
            MENU_SETTINGS -> SettingsActivity::class.java
            MENU_ACCOUNT -> AccountActivity::class.java
            MENU_ABOUT -> AboutActivity::class.java
            else -> return super.onOptionsItemSelected(item)
        }
        startActivity(Intent(this, target))
        return true
    }

    // ---- view helpers ----

    protected fun lp(top: Int = 0) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(top) }

    protected fun text(s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    protected fun sectionLabel(s: String) = text(s, 13f, c(R.color.text_2), bold = true).apply {
        setPadding(px(4), px(24), 0, px(8))
    }

    protected fun round(color: Int, r: Float) = GradientDrawable().apply { setColor(color); cornerRadius = r * dp }

    protected fun box(fill: Int, stroke: Int, r: Float = 10f) = GradientDrawable().apply {
        setColor(fill); setStroke(px(1).coerceAtLeast(1), stroke); cornerRadius = r * dp
    }

    protected fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = box(c(R.color.card), c(R.color.border), 14f)
        setPadding(px(16), px(16), px(16), px(16))
    }

    private var selectedTab = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedTab = savedInstanceState?.getInt("selectedTab") ?: 0
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("selectedTab", selectedTab)
        super.onSaveInstanceState(outState)
    }

    protected fun tabs(parent: LinearLayout, vararg titles: Int): List<LinearLayout> {
        val strip = LinearLayout(this).apply { background = round(c(R.color.section), 12f) }
        parent.addView(strip, lp(top = 6))
        val panels = titles.map {
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                parent.addView(this, lp(top = 8))
            }
        }
        fun select(index: Int) {
            selectedTab = index
            panels.forEachIndexed { i, panel ->
                val active = i == index
                panel.visibility = if (active) View.VISIBLE else View.GONE
                (strip.getChildAt(i) as TextView).apply {
                    isSelected = active
                    background = if (active) round(c(R.color.accent_dim), 12f) else null
                    setTextColor(c(if (active) R.color.accent else R.color.text_2))
                }
            }
        }
        titles.forEachIndexed { i, title ->
            strip.addView(text(getString(title), 14f, c(R.color.text), bold = true).apply {
                gravity = Gravity.CENTER
                minHeight = px(48)
                setOnClickListener { select(i) }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        select(selectedTab.coerceIn(panels.indices))
        return panels
    }

    protected fun callGuide() = card().apply {
        fun entry(icon: Int, title: Int, detail: Int) {
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(android.widget.ImageView(context).apply {
                setImageResource(icon)
                background = round(c(R.color.accent_dim), 99f)
                setPadding(px(8), px(8), px(8), px(8))
            }, LinearLayout.LayoutParams(px(42), px(42)).apply { marginEnd = px(12) })
            row.addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(getString(title), 16f, c(R.color.text), bold = true))
                addView(text(getString(detail), 14f, c(R.color.text_2)))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(row)
        }
        entry(R.drawable.ic_call_contact, R.string.call_saved, R.string.call_rings)
        addView(divider())
        entry(R.drawable.ic_call_lookup, R.string.call_visible, R.string.call_check)
        addView(divider())
        entry(R.drawable.ic_call_hidden, R.string.call_hidden, R.string.call_phone)
    }

    protected fun divider() = View(this).apply {
        setBackgroundColor(c(R.color.border))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, px(1).coerceAtLeast(1)).apply {
            topMargin = px(14); bottomMargin = px(14)
        }
    }

    protected fun field(value: String, type: Int) = EditText(this).apply {
        setText(value)
        inputType = type
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setTextColor(c(R.color.text))
        background = box(c(R.color.section), c(R.color.border))
        setPadding(px(12), px(10), px(12), px(10))
    }

    protected fun primaryButton(s: String, f: () -> Unit) = text(s, 16f, c(R.color.on_accent), bold = true).apply {
        gravity = Gravity.CENTER
        background = round(c(R.color.accent), 10f)
        setPadding(px(16), px(13), px(16), px(13))
        isClickable = true
        setOnClickListener { f() }
    }

    protected fun secondaryButton(s: String, color: Int, f: () -> Unit) = text(s, 15f, color, bold = true).apply {
        gravity = Gravity.CENTER
        background = box(c(R.color.card), c(R.color.border))
        setPadding(px(16), px(11), px(16), px(11))
        isClickable = true
        setOnClickListener { f() }
    }

    /** Label left, value right; used on Konto and Om. */
    protected fun kvRow(parent: LinearLayout, k: String, v: String?, valueColor: Int = c(R.color.text)) {
        if (v.isNullOrBlank()) return
        val row = LinearLayout(this).apply { setPadding(0, px(8), 0, 0) }
        row.addView(text(k, 14f, c(R.color.text_lo)), LinearLayout.LayoutParams(px(110), WRAP_CONTENT))
        row.addView(text(v, 14f, valueColor), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        parent.addView(row)
    }

    /** Tappable row with a title, a sub line and a trailing hint (opens something). */
    protected fun linkRow(title: String, sub: String?, f: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, px(6), 0, px(6))
        isClickable = true
        setOnClickListener { f() }
        addView(text(title, 16f, c(R.color.text)))
        sub?.let { addView(text(it, 13f, c(R.color.text_2))) }
    }

    companion object {
        private const val MENU_SETTINGS = 1
        private const val MENU_ACCOUNT = 2
        private const val MENU_ABOUT = 3
    }
}
