package com.taz.glasskeys

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/** Text the keyboard types into its own window: the clip search box and the clip editor. */
class LocalText(start: String, val lines: Boolean, private val changed: (LocalText) -> Unit, val done: () -> Unit) {
    val s = StringBuilder(start); var pos = start.length
    fun before(n: Int) = s.substring(maxOf(0, pos - n), pos)
    fun insert(x: String) { s.insert(pos, x); pos += x.length; changed(this) }
    fun cut(n: Int) { val a = maxOf(0, pos - n); s.delete(a, pos); pos = a; changed(this) }
    fun move(by: Int) { pos = (pos + by).coerceIn(0, s.length); changed(this) }
    fun shown() = StringBuilder(s).insert(pos, "\u258F").toString()
}

/** Small helpers so the sheet and the setup screen look alike. */
class Kit(val c: Context, val ink: Int, val accentInk: Int) {
    private val d = c.resources.displayMetrics.density
    fun dp(v: Number) = (v.toFloat() * d).toInt()
    private val font: Typeface by lazy { Typeface.Builder(c.assets, "onest.ttf").setFontVariationSettings("'wght' 520").build() ?: Typeface.DEFAULT }
    private val bold: Typeface by lazy { Typeface.Builder(c.assets, "onest.ttf").setFontVariationSettings("'wght' 680").build() ?: Typeface.DEFAULT_BOLD }
    fun fade(a: Float) = (a * 255).toInt() shl 24 or (ink and 0xFFFFFF)

    fun label(s: String, size: Float = 16f, strong: Boolean = false, a: Float = 1f) = TextView(c).apply { text = s; textSize = size; typeface = if (strong) bold else font; setTextColor(fade(a)); includeFontPadding = false; setLineSpacing(0f, 1.2f) }
    fun pill(color: Int, r: Float = 24f) = GradientDrawable().apply { setColor(color); cornerRadius = r * d }
    fun press(base: Int, r: Float = 24f) = RippleDrawable(ColorStateList.valueOf(fade(.25f)), pill(base, r), pill(-1, r))
    fun button(s: String, on: Boolean = false, act: () -> Unit) = label(s, 15f, true).apply { gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0); minHeight = dp(44); if (on) { background = press(ink); setTextColor(accentInk) } else background = press(fade(.12f)); setOnClickListener { act() } }
    fun icon(id: Int, name: String, act: () -> Unit) = ImageView(c).apply { setImageResource(id); imageTintList = ColorStateList.valueOf(ink); contentDescription = name; val p = dp(11); setPadding(p, p, p, p); background = press(0); setOnClickListener { act() } }
    fun row(vararg v: View) = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; v.forEach { addView(it) } }
    fun column() = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    fun size(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

    /** A row of choices where one is picked. */
    fun choice(names: List<String>, now: Int, pick: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(c).apply { background = pill(fade(.13f), 20f); setPadding(dp(3), dp(3), dp(3), dp(3)) }
        fun paint(at: Int) { for (i in 0 until box.childCount) (box.getChildAt(i) as TextView).apply { background = if (i == at) pill(ink, 18f) else null; setTextColor(if (i == at) accentInk else ink); isSelected = i == at } }
        names.forEachIndexed { i, n -> box.addView(label(n, 14f, true).apply { gravity = Gravity.CENTER; setOnClickListener { paint(i); pick(i) } }, size(0, dp(36), 1f)) }
        paint(now); return box
    }
}

/** Every adjustable setting, used both inside the keyboard and in the app. */
object SettingsPane {
    fun build(k: Kit, changed: () -> Unit, reset: () -> Unit): View {
        val col = k.column()
        fun line(name: String, v: View) { col.addView(k.row().apply { addView(k.label(name, 15f), k.size(0, -2, .8f)); addView(v, k.size(0, -2, 1.4f)); minimumHeight = k.dp(52) }, k.size(-1, -2)) }
        fun slide(name: String, lo: Int, hi: Int, get: () -> Int, set: (Int) -> Unit) = line(name, SeekBar(k.c).apply {
            max = hi - lo; progress = get() - lo; contentDescription = name; progressTintList = ColorStateList.valueOf(k.ink); thumbTintList = ColorStateList.valueOf(k.ink); progressBackgroundTintList = ColorStateList.valueOf(k.fade(.5f)); minimumHeight = k.dp(44)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { if (user) { set(p + lo); changed() } }; override fun onStartTrackingTouch(s: SeekBar?) {}; override fun onStopTrackingTouch(s: SeekBar?) {} })
        })
        fun toggle(name: String, get: Boolean, set: (Boolean) -> Unit) = line(name, k.choice(listOf("Off", "On"), if (get) 1 else 0) { set(it == 1); changed() })
        slide("Glass clearness", 0, 100, { Look.clear }) { Look.clear = it }
        slide("Button edges", 0, 100, { Look.edge }) { Look.edge = it }
        slide("Letter size", 75, 135, { Look.size }) { Look.size = it }
        slide("Glow strength", 20, 160, { Look.glow }) { Look.glow = it }
        val dots = LinearLayout(k.c)
        fun ring() { for (i in 0 until dots.childCount) dots.getChildAt(i).background = if (i == Look.hue) GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(k.dp(2.5f), k.ink) } else null }
        Look.HUES.forEachIndexed { i, a ->
            dots.addView(ImageView(k.c).apply {
                val p = k.dp(7); setPadding(p, p, p, p); contentDescription = Look.HUE_NAMES[i] + " glow"
                setImageDrawable(GradientDrawable(GradientDrawable.Orientation.TL_BR, a.map { it or (0xFF shl 24) }.toIntArray()).apply { shape = GradientDrawable.OVAL; setSize(k.dp(24), k.dp(24)) })
                setOnClickListener { Look.hue = i; ring(); changed() }
            }, k.size(0, k.dp(40), 1f))
        }
        ring(); line("Glow color", dots)
        line("Letters", k.choice(listOf("Auto", "Light", "Dark"), Look.ink) { Look.ink = it; changed() })
        line("Panel side", k.choice(listOf("Left", "Right"), if (Look.left) 0 else 1) { Look.left = it == 0; changed() })
        toggle("Number row", Look.numbers) { Look.numbers = it }
        toggle("Vibrate on tap", Look.buzz) { Look.buzz = it }
        toggle("Autocorrect", Look.correct) { Look.correct = it }
        toggle("Only show when I tap", Look.tapOnly) { Look.tapOnly = it }
        toggle("Skip passwords in Clips", Look.skipSecret) { Look.skipSecret = it }
        col.addView(k.button("Reset look and sizes") { Look.reset(); reset() }, k.size(-1, k.dp(48)).apply { topMargin = k.dp(10) })
        return col
    }
}

/** Clips, emoji and settings, above the keys. Its controls sit at the bottom so a thumb can reach them. */
@SuppressLint("ViewConstructor")
class Sheet(c: Context, private val act: Actions) : LinearLayout(c) {
    interface Actions { fun paste(s: String); fun typeInto(t: LocalText?); fun closeSheet(); fun relook() }

    private val store = ClipStore.get(c)
    private var k = Kit(c, -1, 0xFF0B2127.toInt())
    private val body = FrameLayout(c); private val bar = LinearLayout(c)
    var tab = 0; private set
    private var find = ""; private var searching: LocalText? = null
    private var list: LinearLayout? = null; private var searchText: TextView? = null

    init { orientation = VERTICAL; isClickable = true; elevation = 0f; clipToOutline = true; addView(body, LayoutParams(-1, 0, 1f)); addView(bar, LayoutParams(-1, -2)) }

    fun open(at: Int, dark: Boolean) {
        tab = at; k = if (dark) Kit(context, 0xFF0B2127.toInt(), -1) else Kit(context, -1, 0xFF0B2127.toInt())
        background = GradientDrawable().apply { cornerRadius = k.dp(26).toFloat(); setColor(if (dark) 0xFDE8F1F2.toInt() else 0xFC0A2831.toInt()); setStroke(k.dp(1), k.fade(.35f)) }
        find = ""; searching = null; act.typeInto(null)
        bar.removeAllViews(); bar.gravity = Gravity.CENTER_VERTICAL or if (Look.left) Gravity.START else Gravity.END; bar.setPadding(k.dp(10), k.dp(6), k.dp(8), k.dp(8))
        val seg = k.choice(listOf("Clips", "Emoji", "Settings"), tab) { open(it, dark) }; val x = k.icon(R.drawable.ic_x, "Close") { act.closeSheet() }
        val parts = ArrayList<Pair<View, LayoutParams>>(); parts.add(seg to LayoutParams(k.dp(216), -2))
        if (tab == 0) parts.add(k.icon(R.drawable.ic_plus, "New note") { edit(null) } to LayoutParams(k.dp(44), k.dp(44)))
        parts.add(x to LayoutParams(k.dp(44), k.dp(44))); if (Look.left) parts.reverse(); parts.forEach { bar.addView(it.first, it.second) }
        body.removeAllViews(); body.setPadding(k.dp(14), k.dp(12), k.dp(14), 0)
        when (tab) {
            0 -> clips()
            1 -> emoji()
            else -> body.addView(ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(SettingsPane.build(k, { act.relook() }, { act.relook(); open(2, dark) })) })
        }
    }

    private fun clips() {
        val col = k.column()
        searchText = k.label("Search clips", 16f, false, .75f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.START }
        val box = k.row(ImageView(context).apply { setImageResource(R.drawable.ic_find); imageTintList = ColorStateList.valueOf(k.ink) }).apply {
            background = k.pill(k.fade(.12f)); setPadding(k.dp(14), 0, k.dp(14), 0); (getChildAt(0).layoutParams as LayoutParams).apply { width = k.dp(20); height = k.dp(20); rightMargin = k.dp(10) }
            addView(searchText, k.size(0, -2, 1f)); contentDescription = "Search clips"; setOnClickListener { search() }
        }
        col.addView(box, k.size(-1, k.dp(44))); list = k.column()
        col.addView(ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(list) }, k.size(-1, 0, 1f)); body.addView(col); refresh()
    }

    private fun search() {
        val t = LocalText(find, false, { find = it.s.toString(); searchText?.text = it.shown(); searchText?.setTextColor(k.ink); refresh() }, { })
        searching = t; searchText?.text = t.shown(); act.typeInto(t)
    }

    fun refresh() {
        val l = list ?: return; if (tab != 0) return; l.removeAllViews(); val hits = store.list(find)
        if (hits.isEmpty()) l.addView(k.label(if (find.isBlank()) "Copy something and it will show up here." else "No clips match that search.", 15f).apply { gravity = Gravity.CENTER; setPadding(0, k.dp(28), 0, 0) }, k.size(-1, -2))
        for (h in hits) {
            val words = k.column().apply {
                setPadding(0, k.dp(9), k.dp(6), k.dp(9)); addView(k.label(h.text, 16f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                addView(k.label(if (System.currentTimeMillis() - h.at < 60_000) "Just now" else DateUtils.getRelativeTimeSpanString(h.at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(), 13f, false, .75f).apply { setPadding(0, k.dp(3), 0, 0) })
                background = k.press(0, 12f); setOnClickListener { store.full(h.id)?.let { act.paste(it) } }
            }
            val row = k.row().apply {
                addView(words, k.size(0, -2, 1f)); addView(k.icon(R.drawable.ic_pen, "Edit clip") { edit(h) }, k.size(k.dp(44), k.dp(44)))
                addView(k.icon(R.drawable.ic_bin, "Delete clip") { val whole = store.full(h.id) ?: return@icon; store.delete(h.id); refresh(); undo(whole, h.at) }, k.size(k.dp(44), k.dp(44)))
            }
            l.addView(row); l.addView(View(context).apply { setBackgroundColor(k.fade(.15f)) }, k.size(-1, k.dp(1)))
        }
    }

    private var undoRow: View? = null
    private val hideUndo = Runnable { undoRow?.let { removeView(it) }; undoRow = null }
    private fun undo(text: String, at: Long) {
        removeCallbacks(hideUndo); hideUndo.run()
        val u = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; background = k.pill(k.ink); setPadding(k.dp(18), 0, k.dp(6), 0); addView(k.label("Clip deleted", 15f).apply { setTextColor(k.accentInk) }, k.size(0, -2, 1f)); addView(k.label("Undo", 15f, true).apply { setTextColor(k.accentInk); gravity = Gravity.CENTER; setPadding(k.dp(14), 0, k.dp(14), 0); setOnClickListener { store.restore(text, at); hideUndo.run(); refresh() } }, k.size(-2, k.dp(44))) }
        undoRow = u; addView(u, 1, LayoutParams(-1, -2).apply { setMargins(k.dp(12), 0, k.dp(12), 0) }); postDelayed(hideUndo, 6000)
    }

    private fun edit(clip: Clip?) {
        body.removeAllViews(); list = null; val col = k.column(); val show = k.label("", 17f); val whole = clip?.let { store.full(it.id) } ?: ""
        fun out() { act.typeInto(null); body.removeAllViews(); clips() }
        lateinit var t: LocalText
        fun keep() { val s = t.s.toString().trim(); if (s.isNotEmpty()) { if (clip == null) store.add(s) else store.edit(clip.id, s) }; out() }
        val scroll = ScrollView(context).apply { background = k.pill(k.fade(.1f), 18f); setPadding(k.dp(14), k.dp(12), k.dp(14), k.dp(12)); addView(show) }
        t = LocalText(whole, true, { show.text = it.shown(); if (it.pos == it.s.length) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) } }, { keep() }); show.text = t.shown()
        col.addView(scroll, k.size(-1, 0, 1f))
        col.addView(k.row(k.button("Cancel") { out() }, k.button("Save", true) { keep() }).apply { gravity = Gravity.END; setPadding(0, k.dp(8), 0, 0); (getChildAt(1).layoutParams as LayoutParams).leftMargin = k.dp(8) }, k.size(-1, -2))
        body.addView(col); act.typeInto(t)
    }

    private fun emoji() {
        val all = EMOJI.split(" ").filter { it.isNotEmpty() }
        body.addView(GridView(context).apply {
            numColumns = GridView.AUTO_FIT; columnWidth = k.dp(44); isVerticalScrollBarEnabled = false; selector = k.press(0, 14f); stretchMode = GridView.STRETCH_COLUMN_WIDTH
            adapter = object : BaseAdapter() {
                override fun getCount() = all.size; override fun getItem(i: Int) = all[i]; override fun getItemId(i: Int) = i.toLong()
                override fun getView(i: Int, old: View?, p: ViewGroup?): View = ((old as? TextView) ?: TextView(context).apply { textSize = 26f; gravity = Gravity.CENTER; height = k.dp(46); setTextColor(k.ink) }).apply { text = all[i] }
            }
            setOnItemClickListener { _, _, i, _ -> act.paste("\u0000" + all[i]) }
        })
    }

    companion object {
        private const val EMOJI = "😀 😃 😄 😁 😆 😅 😂 🤣 🥲 😊 😇 🙂 🙃 😉 😌 😍 🥰 😘 😗 😙 😚 😋 😛 😝 😜 🤪 🤨 🧐 🤓 😎 🥸 🤩 🥳 😏 😒 😞 😔 😟 😕 🙁 😣 😖 😫 😩 🥺 😢 😭 😤 😠 😡 🤬 🤯 😳 🥵 🥶 😱 😨 😰 😥 😓 🤗 🤔 🤭 🤫 🤥 😶 😐 😑 😬 🙄 😯 😦 😮 😲 🥱 😴 🤤 😪 😵 🤐 🥴 🤢 🤮 🤧 😷 🤒 🤕 🤑 🤠 😈 👿 👹 👺 🤡 💩 👻 💀 👽 👾 🤖 🎃 " +
            "👋 🤚 🖐 ✋ 🖖 👌 🤌 🤏 ✌️ 🤞 🤟 🤘 🤙 👈 👉 👆 🖕 👇 ☝️ 👍 👎 ✊ 👊 🤛 🤜 👏 🙌 👐 🤲 🤝 🙏 ✍️ 💅 🤳 💪 🧠 👀 👅 👄 💋 " +
            "❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❣️ 💕 💞 💓 💗 💖 💘 💝 🔥 ✨ ⭐ 🌟 💫 💥 💢 💦 💨 💤 💯 ✅ ❌ ❓ ❗ ⚠️ 🚫 🎉 🎊 🎁 🎂 🎈 🏆 🥇 ⚽ 🏀 🏈 ⚾ 🎾 🏐 🎱 🏓 ⛳ 🎮 🎲 🎯 🎵 🎶 🎤 🎧 🎸 🎹 🎬 🎨 " +
            "🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🙈 🙉 🙊 🐔 🐧 🐦 🦅 🦉 🐺 🐴 🦄 🐝 🦋 🐢 🐍 🐙 🐬 🐳 🦈 🌵 🎄 🌲 🌴 🌱 🍀 🌹 🌻 🌸 🌍 🌙 ☀️ ⛅ 🌧 ⛈ ❄️ 🌈 🌊 " +
            "🍎 🍊 🍋 🍌 🍉 🍇 🍓 🍒 🍑 🥭 🍍 🥑 🥦 🌽 🥕 🍞 🧀 🍳 🥓 🍔 🍟 🍕 🌭 🥪 🌮 🌯 🥗 🍝 🍜 🍣 🍦 🍩 🍪 🍫 🍿 ☕ 🍵 🥤 🍺 🍻 🍷 🥃 🍸 🍹 🥂 " +
            "🚗 🚕 🚙 🏎 🚓 🚑 🚒 🚚 🚜 🏍 🚲 ✈️ 🚀 🚁 ⛵ 🏠 🏡 🏢 🏥 🏕 🏖 🏔 ⛺ 📱 💻 ⌨️ 🖥 📷 🎥 📞 📺 ⏰ ⏳ 🔋 💡 🔦 💸 💵 💳 💰 🔧 🔨 🔑 🔒 🔓 📦 📌 📎 ✂️ 📝 📚 📅 📈 📉 🔔 🔍 ♻️ ✔️ ➕ ➖ ➡️ ⬅️ ⬆️ ⬇️"
    }
}
