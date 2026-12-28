package com.taz.glasskeys

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

enum class Mode { NUB, PANEL, VOICE, FULL, ONE }

/** What the board needs from whatever it is typing into. */
interface Host {
    fun before(n: Int): String
    fun commit(s: String)
    fun replace(n: Int, s: String)
    fun backspace()
    fun enter()
    fun capsNow(): Boolean
    fun moveCursor(by: Int)
    fun voice(on: Boolean): Boolean
    fun openSheet(tab: Int)
    fun closeSheet()
    fun latestClip(): String?
    fun regionChanged()
}

/** Draws every glass button and handles every touch. Nothing is drawn behind or around the buttons. */
@SuppressLint("ViewConstructor")
class Board(c: Context, private val host: Host) : View(c) {

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d
    private fun dp(v: Int) = v * d

    // ---------- state ----------
    var mode = Mode.PANEL; private set
    /** Password and number-only fields turn words and swiping off. */
    var plain = false
    var enterIcon = R.drawable.ic_enter
    /** Stands in for the comma in web and email fields. */
    var extraKey = ','
    var words: Words? = null
    private var dark = false

    private class Box(var x: Float = 0f, var y: Float = 0f, var w: Float = 1f, var h: Float = 1f)
    private val r = Box(); private val v = Box(); private val t = Box()
    var started = false; private set
    /** Set for a screen that is dark even when the phone is in light mode. */
    var darkApp = false; set(v) { if (field != v) { field = v; relook() } }
    private var bottomPad = 0f
    private val sw get() = width.toFloat()
    private val sh get() = height - bottomPad
    private fun screenKey() = if (width / d < 560) "cover" else "main"
    val typing get() = mode == Mode.FULL || mode == Mode.ONE

    // ---------- keys ----------
    private class Key(val c: String, val x: Float, val y: Int, val w: Float) {
        var cx = 0f; var cy = 0f; var bx = 0f; var by = 0f; var bw = 0f; var bh = 0f
        var e = 0f; var hold = 0
        val letter = c.length == 1 && c[0] in 'a'..'z'
    }

    private var keys = ArrayList<Key>(); private var rows = 4
    private var page = 0
    private var shift = 0; private var shiftAt = 0L; private var spaceAt = 0L
    private var kw = 1f; private var kh = 1f; private var top = 0f; private var gap = 0f; private var rad = 0f; private var cs = 0f
    private val ctlX = FloatArray(4); private val ctlE = FloatArray(4)
    private var letterSize = 20f

    // ---------- suggestions ----------
    private class Pill(val text: String, val bold: Boolean, val clip: Boolean, val act: () -> Unit) { var x = 0f; var w = 0f }
    private var pills = listOf<Pill>()
    private var live: String? = null
    private class Swiped(var full: String, val lead: String, var list: List<String>)
    private var swiped: Swiped? = null
    private class Undo(val typed: String, val fixed: String)
    private var undo: Undo? = null

    // ---------- drawing tools ----------
    private val fonts = Array(9) { i ->
        Typeface.Builder(c.assets, "onest.ttf").setFontVariationSettings("'wght' ${560 + i * 40}").build() ?: Typeface.DEFAULT_BOLD
    }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val light = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val glassNode = RenderNode("glass")
    private val icons = HashMap<Int, Bitmap>()
    private var glows = arrayOf<Bitmap>()
    private val box = RectF()
    private var kbAlpha = 0f; private var panelAlpha = 0f
    private var last = 0L
    private var namesUntil = 0L
    private var toast: String? = null; private var toastUntil = 0L
    var loudness = 0f; private var amp = 0f


    /** Picks up any change from Settings. */
    fun relook() {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        dark = Look.ink == 2 || (Look.ink == 0 && !night && !darkApp)
        icons.clear()
        glows = Array(GLOWS) { i ->
            val q = Look.hueAt(i / (GLOWS - 1f)); val b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = RadialGradient(64f, 64f, 64f, intArrayOf(alpha(Look.mix(q, 0xFFFFFF, .55f), .95f), alpha(q, .72f), alpha(q, .24f), alpha(q, 0f)),
                floatArrayOf(0f, .18f, .48f, 1f), Shader.TileMode.CLAMP)
            Canvas(b).drawRect(0f, 0f, 128f, 128f, p); b
        }
        build()
        if (started) go(mode)
    }

    private fun alpha(rgb: Int, a: Float) = (a.coerceIn(0f, 1f) * 255).roundToInt() shl 24 or (rgb and 0xFFFFFF)
    private val inkColor get() = if (dark) 0xFF0B2127.toInt() else Color.WHITE
    private val haloColor get() = if (dark) 0xF2FFFFFF.toInt() else 0xD9001218.toInt()

    // ---------- where things sit ----------
    private fun limits(m: Mode): FloatArray = if (m == Mode.PANEL) floatArrayOf(dp(36), dp(88), dp(164), min(dp(400), sh - dp(40)))
    else floatArrayOf(min(dp(190), sw - dp(8)), sw - dp(8), dp(154), max(dp(200), sh * .72f))

    private fun home(m: Mode): Box {
        val cover = screenKey() == "cover"; val o = Box(); var side: Float; var by: Float
        when (m) {
            Mode.VOICE -> { val q = home(Mode.PANEL); val one = (q.h - dp(24)) / 4; q.h = one * 3 + dp(16); return q }
            Mode.PANEL -> { o.w = dp(46); o.h = min(dp(208), sh * .6f); side = dp(8); by = dp(84) }
            Mode.FULL -> { o.w = sw - dp(8); o.h = min(dp(if (cover) 250 else 262), sh * .5f); side = dp(4); by = dp(4) }
            Mode.ONE -> { o.w = min(if (cover) sw * .74f else dp(310), sw - dp(8)); o.h = min(dp(236), sh * .5f); side = dp(4); by = dp(4) }
            Mode.NUB -> { o.w = dp(11); o.h = dp(74); side = 0f; by = home(Mode.PANEL).let { sh - it.y - it.h / 2 } - o.h / 2 }
        }
        if (m != Mode.NUB) Look.box(screenKey() + m)?.let { s ->
            val l = limits(m); o.w = dp(s[0]).coerceIn(l[0], l[1]); o.h = dp(s[1]).coerceIn(l[2], max(l[2], l[3])); side = dp(s[2]); by = dp(s[3])
        }
        o.x = if (Look.left) side else sw - side - o.w; o.y = sh - by - o.h
        if (m != Mode.NUB) { o.x = o.x.coerceIn(dp(4), max(dp(4), sw - o.w - dp(4))); o.y = o.y.coerceIn(dp(6), max(dp(6), sh - o.h - dp(4))) }
        return o
    }

    private fun docked() = typing && sh - (t.y + t.h) < dp(40)

    /** The app is pushed up only by a keyboard resting on the bottom edge. Everything else floats. */
    fun contentTop(): Int? = if (started && docked()) max(0f, t.y - dp(4)).toInt() else null

    fun touchArea(out: Rect) {
        val m = when (mode) { Mode.NUB -> dp(14); Mode.PANEL, Mode.VOICE -> dp(8); else -> dp(14) }
        out.set((t.x - m).toInt(), (t.y - m).toInt(), (t.x + t.w + m).toInt(), (t.y + t.h + m + bottomPad.coerceAtMost(dp(4))).toInt())
    }

    /** Where the buttons are on the real screen, for the automatic test. Never logs anything typed. */
    fun report() { if (!started) return; val at = IntArray(2); getLocationOnScreen(at); android.util.Log.d("GlassKeys", "$mode ${t.x + at[0]} ${t.y + at[1]} ${t.w} ${t.h} $bottomPad $width $height") }

    fun target() = RectF(t.x, t.y, t.x + t.w, t.y + t.h)

    /** Slides the small buttons in, as when a text box has just been tapped. */
    fun arrive() {
        started = true; mode = Mode.PANEL; page = 0; shift = 0; swiped = null; undo = null; kbAlpha = 0f; panelAlpha = 0f
        if (width == 0) return
        place(home(Mode.PANEL)); r.x = if (Look.left) -r.w - dp(20) else sw + dp(20)
        if (!Look.seen) { Look.seen = true; namesUntil = SystemClock.uptimeMillis() + 5000 }
        host.regionChanged(); wake()
    }

    /** Carries on in the same mode after the phone folds, unfolds or switches between light and dark. */
    fun resume(m: Mode) { arrive(); if (m == Mode.VOICE) return; go(m); if (width > 0) place(home(m)) }

    /** Slides off the side, just before the window closes. */
    fun slideOut() { if (width > 0) { t.x = if (Look.left) -r.w - dp(24) else sw + dp(24); wake() } }

    fun leave() { started = false; cancelTouches(); if (mode == Mode.VOICE) host.voice(false); mode = Mode.PANEL; invalidate() }

    private fun place(b: Box) {
        t.x = b.x; t.y = b.y; t.w = b.w; t.h = b.h; r.x = b.x; r.y = b.y; r.w = b.w; r.h = b.h; v.x = 0f; v.y = 0f; v.w = 0f; v.h = 0f; layoutKeys()
    }

    fun go(m: Mode) {
        val was = mode; val wasTyping = typing
        if (was == Mode.VOICE && m != Mode.VOICE) host.voice(false)
        mode = m
        if (width == 0) return
        val b = if (m == Mode.VOICE) home(m).also { it.y = home(Mode.PANEL).y } else home(m)
        t.x = b.x; t.y = b.y; t.w = b.w; t.h = b.h
        if (typing) { if (!wasTyping) { page = 0; build() }; autoShift(); suggest() } else host.closeSheet()
        host.regionChanged(); wake()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { readInsets(); if (started) { if (typing) { build(); autoShift() }; place(home(mode)); suggest(); host.regionChanged() } }
    override fun onApplyWindowInsets(i: WindowInsets): WindowInsets { post { val b = bottomPad; readInsets(); if (b != bottomPad && started && width > 0) { place(home(mode)); host.regionChanged(); invalidate() } }; return i }

    /** Keeps clear of the navigation bar when this window reaches under it. */
    private fun readInsets() {
        val nav = rootWindowInsets?.getInsets(WindowInsets.Type.navigationBars())?.bottom ?: 0
        val at = IntArray(2); getLocationInWindow(at)
        val below = rootView.height - (at[1] + height)
        bottomPad = max(0, nav - max(0, below)).toFloat()
    }

    private fun build() {
        val list = ArrayList<Key>(); var y = 0
        if (Look.numbers && page == 0) { "1234567890".forEachIndexed { i, ch -> list.add(Key("$ch", i.toFloat(), y, 1f)) }; y++ }
        val set = when (page) { 0 -> Words.ROWS; 1 -> SYM1; else -> SYM2 }
        set.forEachIndexed { j, row ->
            val off = (10 - row.length) / 2f
            if (j == 2) list.add(Key(if (page == 0) "shift" else "more", 0f, y, 1.5f))
            row.forEachIndexed { i, ch -> list.add(Key("$ch", off + i, y, 1f)) }
            if (j == 2) list.add(Key("back", 8.5f, y, 1.5f))
            y++
        }
        list.add(Key("sym", 0f, y, 1.5f)); list.add(Key("$extraKey", 1.5f, y, 1f)); list.add(Key("space", 2.5f, y, 5f))
        list.add(Key(".", 7.5f, y, 1f)); list.add(Key("enter", 8.5f, y, 1.5f))
        keys = list; rows = y + 1; layoutKeys(); invalidate()
    }

    private fun layoutKeys() {
        if (typing) {
            cs = (r.w * .115f).coerceIn(dp(26), dp(36)); top = cs + dp(8); kw = r.w / 10; kh = max(1f, (r.h - top) / rows)
            gap = (min(kw, kh) * .13f).coerceIn(dp(2), dp(6)); rad = (min(kw, kh) * .3f).coerceIn(dp(4), dp(16))
            letterSize = min(kh * .54f, (kw - gap) * .74f).coerceIn(dp(8), dp(34)) * Look.size / 100
            for (k in keys) {
                k.cx = (k.x + k.w / 2) * kw; k.cy = top + (k.y + .5f) * kh; k.bx = k.x * kw + gap / 2; k.by = top + k.y * kh + gap / 2
                k.bw = max(1f, k.w * kw - gap); k.bh = max(1f, kh - gap)
            }
            for (i in 0..3) ctlX[i] = if (Look.left) gap / 2 + i * (cs + dp(6)) else r.w - cs - gap / 2 - i * (cs + dp(6))
            layoutPills()
        }
        record()
    }

    // ---------- the glass ----------
    /** The glass changes only when the shape does, so it is recorded once and replayed each frame. */
    private fun record() {
        val w = max(1, r.w.toInt()); val h = max(1, r.h.toInt()); val m = dp(8).toInt()
        glassNode.setPosition(-m, -m, w + m, h + m); glassNode.clipToBounds = false
        val c = glassNode.beginRecording(w + 2 * m, h + 2 * m)
        c.translate(m.toFloat(), m.toFloat())
        try {
            when (mode) {
                Mode.FULL, Mode.ONE -> { for (k in keys) glass(c, k.bx, k.by, k.bw, k.bh, rad); for (x in ctlX) glass(c, x, 0f, cs, cs, cs / 2) }
                Mode.NUB -> glass(c, 0f, 0f, r.w, r.h, r.w / 2)
                else -> for (i in 0 until buttons()) { val b = button(i); glass(c, b.left, b.top, b.width(), b.height(), min(b.width(), b.height()) / 2) }
            }
        } finally { glassNode.endRecording() }
    }

    private fun buttons() = if (mode == Mode.VOICE) 3 else 4
    private fun button(i: Int): RectF {
        val n = buttons(); val g = dp(8); val one = (r.h - g * (n - 1)) / n
        return RectF(0f, i * (one + g), r.w, i * (one + g) + one)
    }

    private fun glass(c: Canvas, x: Float, y: Float, w: Float, h: Float, q: Float) {
        val e = Look.edge / 100f; val tint = (1 - Look.clear / 100f) * .7f; val rr = min(q, min(w, h) / 2)
        c.save(); c.translate(x, y)
        if (e > 0) { // a faint shadow keeps the edge visible on white
            line.shader = null; line.strokeWidth = dp(1.6f)
            for (i in 0..1) { line.color = alpha(if (dark) 0x103842 else 0x001016, (if (i == 0) .17f else .08f) * e); val o = dp(.6f + i * 1.3f); box.set(-o * .4f, o * .3f, w + o * .4f, h + o); c.drawRoundRect(box, rr + o * .4f, rr + o * .4f, line) }
        }
        box.set(0f, 0f, w, h); fill.shader = null
        fill.color = alpha(if (dark) 0xE4EFF0 else 0x08222A, (if (dark) .14f else .02f) + tint); c.drawRoundRect(box, rr, rr, fill)
        if (e > 0) {
            val a = min(.3f, dp(8) / h); val z = max(.72f, 1 - dp(6) / h)
            fun wh(f: Float) = alpha(0xFFFFFF, f * e)
            fill.color = Color.WHITE
            fill.shader = if (dark) LinearGradient(0f, 0f, 0f, h, intArrayOf(wh(.55f), wh(.24f), wh(.08f), wh(.10f), wh(.32f)), floatArrayOf(0f, a, .46f, z, 1f), Shader.TileMode.CLAMP)
            else LinearGradient(0f, 0f, 0f, h, intArrayOf(wh(.40f), wh(.14f), wh(.02f), wh(.03f), wh(.24f)), floatArrayOf(0f, a, .46f, z, 1f), Shader.TileMode.CLAMP)
            c.drawRoundRect(box, rr, rr, fill); fill.shader = null
            val s = dp(1.15f); line.strokeWidth = s; line.color = Color.WHITE; box.inset(s / 2, s / 2)
            line.shader = if (dark) LinearGradient(0f, 0f, 0f, h, intArrayOf(alpha(0x103842, .20f * e), alpha(0x103842, .30f * e)), null, Shader.TileMode.CLAMP)
            else LinearGradient(0f, 0f, 0f, h, intArrayOf(wh(.92f), wh(.40f), wh(.26f), wh(.62f)), floatArrayOf(0f, .24f, .7f, 1f), Shader.TileMode.CLAMP)
            c.drawRoundRect(box, rr - s / 2, rr - s / 2, line); line.shader = null
        }
        c.restore()
    }

    /** Icons are drawn once with their halo baked in, then scaled. */
    private fun icon(c: Canvas, id: Int, cx: Float, cy: Float, size: Float, a: Float = 1f) {
        val b = icons.getOrPut(id) {
            val n = dp(40).toInt(); val m = n / 5; val plainB = Bitmap.createBitmap(n + 2 * m, n + 2 * m, Bitmap.Config.ARGB_8888)
            context.getDrawable(id)!!.mutate().apply { setTint(inkColor); setBounds(m, m, m + n, m + n); draw(Canvas(plainB)) }
            val out = Bitmap.createBitmap(plainB.width, plainB.height, Bitmap.Config.ARGB_8888); val cc = Canvas(out); val off = IntArray(2)
            val halo = plainB.extractAlpha(Paint().apply { maskFilter = BlurMaskFilter(dp(3), BlurMaskFilter.Blur.NORMAL) }, off)
            val p = Paint().apply { color = haloColor }
            cc.drawBitmap(halo, off[0].toFloat(), off[1].toFloat(), p); cc.drawBitmap(halo, off[0].toFloat(), off[1] + dp(1), p); cc.drawBitmap(plainB, 0f, 0f, null); out
        }
        val h = size * 1.4f / 2; box.set(cx - h, cy - h, cx + h, cy + h); pic.alpha = (a * 255).toInt(); c.drawBitmap(b, null, box, pic)
    }

    private fun letter(c: Canvas, s: String, cx: Float, cy: Float, size: Float, weight: Int, color: Int = inkColor, halo: Float = 1f) {
        ink.typeface = fonts[weight.coerceIn(0, 8)]; ink.textSize = size; ink.color = color
        val base = cy - (ink.ascent() + ink.descent()) / 2
        ink.setShadowLayer(dp(if (dark) 4f else 3f) * halo, 0f, if (dark) 0f else dp(.8f), haloColor); c.drawText(s, cx, base, ink)
    }

    // ---------- drawing ----------
    private fun wake() { postInvalidateOnAnimation() }

    override fun onDraw(c: Canvas) {
        if (!started || width == 0) return
        val now = SystemClock.uptimeMillis(); val dt = if (last == 0L || now - last > 100) .016f else min(.032f, (now - last) / 1000f); last = now
        var busy = step(dt)
        val wantKb = if (typing) 1f else 0f; val wantPanel = if (mode == Mode.PANEL || mode == Mode.VOICE) 1f else 0f
        kbAlpha += (wantKb - kbAlpha) * (1 - exp(-16 * dt)); panelAlpha += (wantPanel - panelAlpha) * (1 - exp(-16 * dt))
        if (abs(wantKb - kbAlpha) > .01f || abs(wantPanel - panelAlpha) > .01f) busy = true else { kbAlpha = wantKb; panelAlpha = wantPanel }
        c.save(); c.translate(r.x, r.y)
        if (typing) busy = glowStep(dt, now) || busy
        c.drawRenderNode(glassNode)
        if (typing) { drawGlow(c, now); drawKeys(c) } else if (mode != Mode.NUB) busy = drawPanel(c, now) || busy
        c.restore()
        busy = drawToast(c, now) || busy
        if (busy) wake() else last = 0L
    }

    private fun step(dt: Float): Boolean {
        if (grab != null) return false
        var moving = false
        fun one(a: Float, to: Float, vel: Float): Pair<Float, Float> {
            var p = a; var q = vel; val h = dt / 2
            repeat(2) { q += ((to - p) * 330 - q * 29) * h; p += q * h }
            return if (abs(to - p) > .4f || abs(q) > 6) { moving = true; Pair(p, q) } else Pair(to, 0f)
        }
        val before = r.x + r.y * 3 + r.w * 7 + r.h * 11; val w = r.w; val h = r.h
        one(r.x, t.x, v.x).let { r.x = it.first; v.x = it.second }; one(r.y, t.y, v.y).let { r.y = it.first; v.y = it.second }
        one(r.w, t.w, v.w).let { r.w = max(1f, it.first); v.w = it.second }; one(r.h, t.h, v.h).let { r.h = max(1f, it.first); v.h = it.second }
        if (r.w != w || r.h != h) layoutKeys() else if (shapeMode != mode) layoutKeys()
        shapeMode = mode
        return moving || before != r.x + r.y * 3 + r.w * 7 + r.h * 11
    }
    private var shapeMode = Mode.NUB

    private fun glowStep(dt: Float, now: Long): Boolean {
        while (trail.isNotEmpty() && now - trail.first().at > LIFE) trail.removeFirst()
        var any = trail.isNotEmpty() || touches.isNotEmpty()
        for (k in keys) {
            var want = if (k.hold > 0) 1f else 0f
            for (q in touches.values) if (q.swipe) {
                val g = hypot((q.x - k.cx) / kw, (q.y - k.cy) / kh * 1.05f); want = max(want, exp(-g * g * .62f) * if (k.letter) 1f else .5f)
            }
            k.e += (want - k.e) * (1 - exp(-(if (want > k.e) 26f else 3.4f) * dt)); if (k.e < .004f) k.e = 0f else any = true
        }
        for (i in 0..3) { ctlE[i] *= exp(-3.2f * dt); if (ctlE[i] < .01f) ctlE[i] = 0f else any = true }
        return any
    }

    private fun drawGlow(c: Canvas, now: Long) {
        val str = Look.glow / 100f; light.blendMode = if (dark) BlendMode.SRC_OVER else BlendMode.PLUS; line.blendMode = light.blendMode; fill.blendMode = light.blendMode
        fun sprite(x: Float) = glows[(x / r.w * (GLOWS - 1)).roundToInt().coerceIn(0, GLOWS - 1)]
        fun lit(cx: Float, cy: Float, l: Float, tp: Float, w: Float, h: Float, q: Float, e: Float, wide: Float, tall: Float) {
            light.alpha = (min(1f, e.pow(1.25f) * .72f * str) * 255).toInt()
            box.set(cx - wide / 2, cy - tall / 2, cx + wide / 2, cy + tall / 2); c.drawBitmap(sprite(cx), null, box, light)
            val hue = Look.hueAt(cx / r.w); box.set(l, tp, l + w, tp + h)
            fill.shader = null; fill.color = alpha(hue, min(.8f, e * .4f * str)); c.drawRoundRect(box, q, q, fill)
            line.strokeWidth = dp(1.6f); line.color = alpha(if (dark) Look.mix(hue, 0, .25f) else Look.mix(hue, 0xFFFFFF, .45f), min(1f, e * 1.1f)); c.drawRoundRect(box, q, q, line)
        }
        val s0 = max(min(kw, kh) * 1.5f, max(kw, kh)) * 2.15f
        for (k in keys) if (k.e > .01f) { val s = s0 * (.74f + .26f * k.e); lit(k.cx, k.cy, k.bx, k.by, k.bw, k.bh, rad, k.e, if (k.c == "space") kw * 6 else s, if (k.c == "space") kh * 1.5f else s) }
        for (i in 0..3) if (ctlE[i] > 0) lit(ctlX[i] + cs / 2, cs / 2, ctlX[i], 0f, cs, cs, cs / 2, ctlE[i], cs * 2.6f, cs * 2.6f)
        val b = min(kw, kh).coerceIn(dp(24), dp(60))
        trail.forEachIndexed { i, p -> if (!p.gap && i % 2 == 0) { val l = 1 - (now - p.at) / LIFE.toFloat(); val s = b * (.55f + 1.05f * l); light.alpha = (l * l * .2f * str * 255).toInt().coerceIn(0, 255); box.set(p.x - s / 2, p.y - s / 2, p.x + s / 2, p.y + s / 2); c.drawBitmap(sprite(p.x), null, box, light) } }
        for (pass in 0..1) {
            var a: Dot? = null
            for (p in trail) {
                val q = a; if (q != null && !p.gap && !q.gap) {
                    val l = 1 - (now - p.at) / LIFE.toFloat(); val hue = Look.hueAt(p.x / r.w); line.strokeWidth = max(1f, b * (if (pass == 0) .17f else .07f) * (.25f + .75f * l))
                    line.color = alpha(if (dark) Look.mix(hue, 0, if (pass == 0) .15f else .4f) else if (pass == 0) hue else 0xFFFFFF, l * (if (pass == 0) .45f else .85f) * min(1.1f, str + .2f)); c.drawLine(q.x, q.y, p.x, p.y, line)
                }
                a = p
            }
        }
        line.blendMode = BlendMode.SRC_OVER; fill.blendMode = BlendMode.SRC_OVER
    }

    private fun drawKeys(c: Canvas) {
        val fade = kbAlpha < .99f; if (fade) c.saveLayerAlpha(-dp(8), -dp(8), r.w + dp(8), r.h + dp(8), (kbAlpha * 255).toInt())
        for (k in keys) {
            if (k.c == "space") continue
            c.save(); if (k.e > 0 && k.c != "sym" && k.c != "more") { c.translate(0f, -k.e * kh * .1f); val s = 1 + k.e * .46f; c.scale(s, s, k.cx, k.cy) }
            when (k.c) {
                "shift" -> icon(c, when (shift) { 0 -> R.drawable.ic_shift; 1 -> R.drawable.ic_shift_on; else -> R.drawable.ic_shift_lock }, k.cx, k.cy, letterSize)
                "back" -> icon(c, R.drawable.ic_back, k.cx, k.cy, letterSize)
                "enter" -> icon(c, enterIcon, k.cx, k.cy, letterSize)
                "sym" -> letter(c, if (page == 0) "?123" else "abc", k.cx, k.cy, letterSize * .62f, 3)
                "more" -> letter(c, if (page == 1) "=\\<" else "?123", k.cx, k.cy, letterSize * .62f, 3)
                else -> letter(c, if (k.letter && shift > 0) k.c.uppercase() else k.c, k.cx, k.cy, letterSize, (k.e * 8).roundToInt(),
                    if (dark && k.e > .02f) alpha(Look.mix(0x0B2127, Look.mix(Look.hueAt(k.cx / r.w), 0, .45f), k.e), 1f) else inkColor)
            }
            c.restore()
        }
        val ids = intArrayOf(R.drawable.ic_tuck, if (mode == Mode.FULL) R.drawable.ic_one else R.drawable.ic_full, R.drawable.ic_mic, R.drawable.ic_clips)
        for (i in 0..3) { val x = ctlX[i] + cs / 2; c.save(); if (i == 0 && Look.left) c.scale(-1f, 1f, x, cs / 2); icon(c, ids[i], x, cs / 2, cs * .6f); c.restore() }
        for (p in pills) {
            box.set(p.x, 0f, p.x + p.w, cs); fill.shader = null; fill.color = if (dark) 0xCCFFFFFF.toInt() else 0x73041A21; c.drawRoundRect(box, cs / 2, cs / 2, fill)
            line.strokeWidth = dp(1); line.color = alpha(if (dark) 0x103842 else 0xFFFFFF, if (dark) .22f else .5f); c.drawRoundRect(box, cs / 2, cs / 2, line)
            val shown = fit(p.text, p.w - dp(22) - if (p.clip) dp(20) else 0f, if (p.bold) 5 else 1)
            if (p.clip) icon(c, R.drawable.ic_clips, p.x + dp(19), cs / 2, dp(15))
            letter(c, shown, p.x + p.w / 2 + if (p.clip) dp(10) else 0f, cs / 2, pillText(), if (p.bold) 5 else 1)
        }
        if (fade) c.restore()
    }

    private fun drawPanel(c: Canvas, now: Long): Boolean {
        val fade = panelAlpha < .99f; if (fade) c.saveLayerAlpha(-dp(220), -dp(40), r.w + dp(220), r.h + dp(40), (panelAlpha * 255).toInt())
        val ids = intArrayOf(R.drawable.ic_mic, R.drawable.ic_full, R.drawable.ic_one, R.drawable.ic_gear); val s = (r.w * .5f).coerceIn(dp(16), dp(40)); var busy = false
        for (i in 0 until buttons()) {
            val b = button(i)
            if (i == 0 && mode == Mode.VOICE) {
                amp += (loudness - amp) * .2f; busy = true
                val q = min(b.width(), b.height()) / 2; val g = b.width() * (1.7f + amp * 1.1f)
                light.blendMode = if (dark) BlendMode.SRC_OVER else BlendMode.PLUS; light.alpha = (120 + amp * 135).toInt().coerceIn(0, 255)
                box.set(b.centerX() - g / 2, b.centerY() - g / 2, b.centerX() + g / 2, b.centerY() + g / 2); c.drawBitmap(hot, null, box, light)
                fill.shader = null; fill.color = 0x66FF844C; c.drawRoundRect(b, q, q, fill); line.strokeWidth = dp(1.6f); line.color = if (dark) 0xFFC8431A.toInt() else 0xE6FFFFFF.toInt(); c.drawRoundRect(b, q, q, line)
                fill.color = inkColor; val bw = b.width() * .075f
                for (j in 0..3) { val hh = b.height() * .26f * (.22f + amp * (.55f + .45f * sin(now / (92.0 + j * 23) + j * 1.9).toFloat())); val x = b.centerX() + (j - 1.5f) * bw * 1.9f; box.set(x - bw / 2, b.centerY() - hh, x + bw / 2, b.centerY() + hh); c.drawRoundRect(box, bw / 2, bw / 2, fill) }
            } else icon(c, ids[i], b.centerX(), b.centerY(), s)
            if (now < namesUntil) {
                busy = true; val n = NAMES[i]; ink.typeface = fonts[3]; ink.textSize = dp(15); val w = ink.measureText(n) + dp(26); val a = min(1f, (namesUntil - now) / 300f)
                val x = if (Look.left) b.right + dp(12) else b.left - dp(12) - w; box.set(x, b.centerY() - dp(17), x + w, b.centerY() + dp(17)); fill.color = alpha(0x04161C, .95f * a); c.drawRoundRect(box, dp(17), dp(17), fill)
                ink.clearShadowLayer(); ink.color = alpha(0xFFFFFF, a); c.drawText(n, x + w / 2, b.centerY() - (ink.ascent() + ink.descent()) / 2, ink)
            }
        }
        if (fade) c.restore()
        return busy
    }

    private val hot: Bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).also {
        Canvas(it).drawRect(0f, 0f, 128f, 128f, Paint().apply { shader = RadialGradient(64f, 64f, 64f, intArrayOf(0xE6FF9A5E.toInt(), 0x8CFF844C.toInt(), 0x00FF844C), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP) })
    }

    fun say(s: String, ms: Long = 1700) { toast = s; toastUntil = SystemClock.uptimeMillis() + ms; wake() }
    fun flashClips() { ctlE[3] = 1f; wake() }

    private fun drawToast(c: Canvas, now: Long): Boolean {
        val s = toast ?: return false; val left = toastUntil - now; if (left <= 0) { toast = null; return true }
        val a = min(1f, left / 200f); ink.typeface = fonts[2]; ink.textSize = dp(15); val w = min(sw - dp(24), ink.measureText(s) + dp(32)); val h = dp(38)
        val x: Float; val y: Float
        if (typing) { x = (r.x + (r.w - w) / 2).coerceIn(dp(12), max(dp(12), sw - w - dp(12))); y = max(dp(8), r.y - h - dp(10)) } else { x = if (Look.left) min(sw - w - dp(12), r.x + r.w + dp(12)) else max(dp(12), r.x - w - dp(12)); y = (r.y + r.h / 2 - h / 2).coerceIn(dp(8), max(dp(8), sh - h - dp(8))) }
        box.set(x, y, x + w, y + h); fill.shader = null; fill.color = alpha(0x04161C, .94f * a); c.drawRoundRect(box, h / 2, h / 2, fill)
        ink.clearShadowLayer(); ink.color = alpha(0xFFFFFF, a); c.drawText(fit(s, w - dp(24), 2), x + w / 2, y + h / 2 - (ink.ascent() + ink.descent()) / 2, ink)
        return true
    }

    // ---------- suggestions ----------
    private fun pillText() = min(dp(16), cs * .47f)
    private fun fit(s: String, w: Float, weight: Int): String {
        ink.typeface = fonts[weight]; ink.textSize = pillText().takeIf { typing } ?: dp(15)
        val one = s.replace('\n', ' ').take(120); if (ink.measureText(one) <= w) return one
        val n = ink.breakText(one, true, max(0f, w - ink.measureText("…")), null); return one.take(n).trimEnd() + "…"
    }

    private fun layoutPills() {
        val room = r.w - 4 * (cs + dp(6)) - dp(4); val out = ArrayList<Pill>(); var used = 0f
        for (p in all) {
            ink.typeface = fonts[if (p.bold) 5 else 1]; ink.textSize = pillText()
            val w = ink.measureText(p.text.replace('\n', ' ').take(120)) + dp(24) + if (p.clip) dp(20) else 0f
            if (out.isNotEmpty() && used + w > room) break
            p.w = min(w, max(0f, room)); p.x = if (Look.left) r.w - room + used else room - used - p.w; used += p.w + dp(6); out.add(p)
            if (used > room) break
        }
        pills = if (room > dp(40)) out else emptyList()
    }
    private var all = listOf<Pill>()

    private fun afterSwipe(): Swiped? = swiped?.takeIf { host.before(it.full.length + 1).endsWith(it.full) && it.full.isNotEmpty() }

    fun suggest() {
        if (!typing) return
        val lv = live
        all = if (lv != null) listOf(Pill(lv, true, false) {}) else if (plain) emptyList() else {
            val s = afterSwipe(); val w = words
            if (s != null) s.list.take(4).mapIndexed { i, x -> Pill(x, i == 0, false) { host.replace(s.full.length, s.lead + x); s.full = s.lead + x; s.list = listOf(x) + s.list.filter { it != x }; suggest() } }
            else {
                val m = tail(host.before(48))
                if (m.isNotEmpty() && w != null) {
                    val up = m[0].isUpperCase()
                    w.suggest(m).mapIndexed { i, x0 ->
                        val x = if (x0.equals(m, true) && w.proper(x0) == x0) m else if (up) x0.replaceFirstChar { it.uppercase() } else x0
                        Pill(x, i == 0, false) { if (x == m && !w.isKnown(m)) learn(m); undo = null; host.replace(m.length, "$x "); autoShift(); suggest() }
                    }.distinctBy { it.text }
                } else host.latestClip()?.let { clip -> listOf(Pill(clip, false, true) { host.commit(clip); autoShift(); suggest() }) } ?: emptyList()
            }
        }
        layoutPills(); wake()
    }

    private fun tail(s: String): String { var i = s.length; while (i > 0 && (s[i - 1].isLetter() || (s[i - 1] == '\'' && i < s.length))) i--; return s.substring(i) }
    var learnedSet: MutableSet<String> = HashSet()
    private fun learn(w: String) { if (w.length > 1 && learnedSet.add(w.lowercase())) Look.setLearned(learnedSet) }

    // ---------- typing ----------
    fun autoShift() { if (shift == 2) return; val s = if (!plain && host.capsNow()) 1 else 0; if (s != shift) { shift = s; wake() } }
    fun cursorMoved() { if (typing && touches.isEmpty()) { autoShift(); suggest() } }
    fun freshField(numeric: Boolean) { page = if (numeric) 1 else 0; swiped = null; undo = null; shift = 0; build(); if (typing) { autoShift(); suggest() } }

    private fun press(k: Key) {
        val c = k.c; val now = SystemClock.uptimeMillis(); val w = words
        when (c) {
            "shift" -> { shift = if (shift == 2) 0 else if (now - shiftAt < 340) 2 else if (shift == 1) 0 else 1; shiftAt = now; wake(); return }
            "sym" -> { page = if (page == 0) 1 else 0; build(); return }
            "more" -> { page = if (page == 1) 2 else 1; build(); return }
            "back" -> {
                val s = afterSwipe(); val u = undo
                if (s != null) host.replace(s.full.length, "")
                else if (u != null && host.before(u.fixed.length + 1).endsWith(u.fixed + " ")) { host.replace(u.fixed.length + 1, u.typed); learn(u.typed) }
                else host.backspace()
                swiped = null; undo = null
            }
            "enter" -> { swiped = null; undo = null; host.enter() }
            "space" -> {
                val b = host.before(48)
                if (!plain && b.length > 1 && b.last() == ' ' && b[b.length - 2].isLetterOrDigit() && now - spaceAt < 420) host.replace(1, ". ")
                else {
                    val m = tail(b); val fixed = if (!plain && Look.correct && m.isNotEmpty() && afterSwipe() == null && b.getOrNull(b.length - m.length - 1).let { it == null || it.isWhitespace() || it in "(\"" }) w?.autocorrect(m) else null
                    if (fixed != null) { val f = if (m[0].isUpperCase()) fixed.replaceFirstChar { it.uppercase() } else fixed; host.replace(m.length, "$f "); undo = Undo(m, f) }
                    else { host.commit(" "); undo = null }
                }
                spaceAt = now; swiped = null; if (page != 0 && !plain) { page = 0; build() }
            }
            else -> {
                if (k.letter && afterSwipe() != null) host.commit(" ")
                host.commit(if (k.letter && shift > 0) c.uppercase() else c); swiped = null; undo = null
                if (shift == 1 && k.letter) shift = 0
            }
        }
        autoShift(); suggest()
    }

    private fun dress(w: String) = when (shift) { 2 -> w.uppercase(); 1 -> w.replaceFirstChar { it.uppercase() }; else -> w }

    private fun commitSwipe(found: List<String>) {
        if (found.isEmpty()) return
        val b = host.before(2); val lead = if (b.isNotEmpty() && !b.last().isWhitespace() && b.last() !in "(\"'@#/-_") " " else ""
        val list = found.map { dress(it) }.distinct(); host.commit(lead + list[0]); swiped = Swiped(lead + list[0], lead, list); undo = null
        if (shift == 1) shift = 0
        autoShift(); suggest()
    }

    // ---------- touch ----------
    private class Dot(val x: Float, val y: Float, val at: Long, val gap: Boolean = false)
    private val trail = ArrayDeque<Dot>()
    private class Touch(val key: Key, val sx: Float, val sy: Float) {
        var x = sx; var y = sy; var swipe = false; var done = false; var cursor = Float.NaN; var repeat: Runnable? = null; var decodedAt = 0L
        var px = FloatArray(128); var py = FloatArray(128); var n = 0
        fun add(a: Float, b: Float) { if (n == px.size) { px = px.copyOf(n * 2); py = py.copyOf(n * 2) }; px[n] = a; py[n++] = b }
    }
    private val touches = LinkedHashMap<Int, Touch>()
    private class Grab(val id: Int, val kind: String, val px: Float, val py: Float, val o: Box) { var moved = 0f }
    private var grab: Grab? = null
    private class Pend(val id: Int, val x: Float, val y: Float)
    private var pend: Pend? = null

    private fun tick(kind: Int = HapticFeedbackConstants.KEYBOARD_TAP) { if (Look.buzz) performHapticFeedback(kind) }

    /** Which invisible edge or corner a touch landed on, if any. */
    private fun edge(x: Float, y: Float): String? {
        if (mode == Mode.NUB || mode == Mode.VOICE) return null
        val out = dp(16); val corner = dp(17); val inner = dp(4)
        if (x < -out || y < -out || x > r.w + out || y > r.h + out) return null
        val l = x < corner; val rt = x > r.w - corner; val u = y < corner; val b = y > r.h - corner
        if ((l || rt) && (u || b) && mode != Mode.PANEL) return (if (u) "n" else "s") + (if (l) "w" else "e")
        val s = (if (y < inner) "n" else if (y > r.h - inner) "s" else "") + (if (x < inner) "w" else if (x > r.w - inner) "e" else "")
        return s.ifEmpty { null }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!started) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> { val i = e.actionIndex; down(e.getPointerId(i), e.getX(i), e.getY(i)) }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                val id = e.getPointerId(i); val q = touches[id]
                if (q != null) for (h in 0 until e.historySize) path(q, e.getHistoricalX(i, h) - r.x, e.getHistoricalY(i, h) - r.y)
                move(id, e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> { val i = e.actionIndex; up(e.getPointerId(i), e.getX(i), e.getY(i)) }
            MotionEvent.ACTION_CANCEL -> cancelTouches()
        }
        return true
    }

    private fun take(id: Int, kind: String, x: Float, y: Float) {
        t.x = r.x; t.y = r.y; t.w = r.w; t.h = r.h; v.x = 0f; v.y = 0f; v.w = 0f; v.h = 0f
        grab = Grab(id, kind, x, y, Box(r.x, r.y, r.w, r.h))
    }

    private fun down(id: Int, ax: Float, ay: Float) {
        val x = ax - r.x; val y = ay - r.y
        if (grab != null) return
        if (mode == Mode.NUB) { tick(); go(Mode.PANEL); return }
        val z = if (touches.isEmpty()) edge(x, y) else null
        if (z != null) { take(id, z, ax, ay); return }
        if (!typing || y < top - dp(4)) { if (pend == null) pend = Pend(id, ax, ay); return }
        for (o in touches.keys.toList()) if (touches[o]?.swipe == false) finish(o)
        val k = keys.minByOrNull { k ->
            val dx = max(0f, abs(x - k.cx) - k.w * kw / 2); val dy = max(0f, abs(y - k.cy) - kh / 2); dx * dx + dy * dy + hypot(x - k.cx, y - k.cy) * 1e-3f
        } ?: return
        tick(); val q = Touch(k, x, y); q.add(x, y); touches[id] = q; k.hold++; k.e = 1f
        if (k.c == "back") q.repeat = object : Runnable { override fun run() { press(k); k.e = 1f; q.done = true; postDelayed(this, 60) } }.also { postDelayed(it, 420) }
        else if (page == 0 && !Look.numbers && k.y == 0 && k.letter) q.repeat = Runnable { // holding the top row types its number
            if (!q.swipe && !q.done) { q.done = true; tick(HapticFeedbackConstants.LONG_PRESS); host.commit("${(k.x.toInt() + 1) % 10}"); swiped = null; suggest() }
        }.also { postDelayed(it, 420) }
        wake()
    }

    private fun path(q: Touch, x: Float, y: Float) {
        val lx = q.px[q.n - 1]; val ly = q.py[q.n - 1]; if (hypot(x - lx, y - ly) < dp(1.5f)) return
        q.add(x, y); if (q.swipe) mark(x, y, lx, ly)
    }

    private fun mark(x0: Float, y0: Float, lx0: Float, ly0: Float) {
        var x = x0; var y = y0; var lx = lx0; var ly = ly0; val z = trail.lastOrNull()
        if (z != null && !z.gap && touches.size < 2) { x = z.x + (x - z.x) * .62f; y = z.y + (y - z.y) * .62f; lx = z.x; ly = z.y }
        val n = max(1, (hypot(x - lx, y - ly) / dp(5)).roundToInt()); val now = SystemClock.uptimeMillis()
        for (i in 1..n) trail.addLast(Dot(lx + (x - lx) * i / n, ly + (y - ly) * i / n, now))
        while (trail.size > 420) trail.removeFirst()
    }

    private fun move(id: Int, ax: Float, ay: Float) {
        pend?.let { p -> if (p.id == id && hypot(ax - p.x, ay - p.y) > dp(11) && mode != Mode.VOICE) { pend = null; take(id, "move", p.x, p.y); tick() } }
        grab?.let { if (it.id == id) { drag(it, ax, ay); return } }
        val q = touches[id] ?: return; val x = ax - r.x; val y = ay - r.y
        path(q, x, y); q.x = x; q.y = y; val far = hypot(x - q.sx, y - q.sy)
        if (q.key.c == "space" && !q.done && (!q.cursor.isNaN() || far > dp(14))) {
            if (q.cursor.isNaN()) q.cursor = q.sx
            val n = ((x - q.cursor) / dp(11)).toInt(); if (n != 0) { q.cursor += n * dp(11); host.moveCursor(n); tick(HapticFeedbackConstants.TEXT_HANDLE_MOVE) }
            return
        }
        if (!q.swipe && q.key.letter && !q.done && !plain && far > min(kw, kh) * .62f) {
            q.swipe = true; q.key.hold--; q.repeat?.let { removeCallbacks(it) }
            for (i in 1 until q.n) mark(q.px[i], q.py[i], q.px[i - 1], q.py[i - 1])
        }
        if (q.swipe) { val now = SystemClock.uptimeMillis(); if (now - q.decodedAt > 80) { q.decodedAt = now; read(q).firstOrNull()?.let { live = dress(it); suggest() } } }
        wake()
    }

    private fun read(q: Touch): List<String> {
        val up = if (Look.numbers) 1 else 0
        return words?.decode(FloatArray(q.n) { q.px[it] / kw }, FloatArray(q.n) { (q.py[it] - top) / kh - up }, q.n) ?: emptyList()
    }

    private fun finish(id: Int, drop: Boolean = false) {
        val q = touches.remove(id) ?: return; q.repeat?.let { removeCallbacks(it) }
        if (!q.swipe) q.key.hold = max(0, q.key.hold - 1)
        live = null; trail.addLast(Dot(0f, 0f, SystemClock.uptimeMillis(), true))
        if (drop) { suggest(); return }
        if (q.swipe) { val f = read(q); if (f.isEmpty()) suggest() else { commitSwipe(f); tick() } } else if (!q.done && q.cursor.isNaN()) press(q.key)
        wake()
    }

    private fun up(id: Int, ax: Float, ay: Float) {
        pend?.let { p -> if (p.id == id) { pend = null; tapButton(p.x - r.x, p.y - r.y); return } }
        grab?.let { if (it.id == id) { drop(it, ax, ay); return } }
        finish(id)
    }

    private fun cancelTouches() { pend = null; grab?.let { grab = null; go(mode) }; for (k in touches.keys.toList()) finish(k, true) }

    /** Taps on the small buttons and on the row above the letters. */
    private fun tapButton(x: Float, y: Float) {
        if (!typing) {
            val n = buttons(); val i = (y / (r.h / n)).toInt().coerceIn(0, n - 1); tick(); namesUntil = 0
            when (i) { 0 -> if (mode == Mode.VOICE) go(Mode.PANEL) else startVoice(); 1 -> go(Mode.FULL); 2 -> go(Mode.ONE); else -> { go(Mode.FULL); host.openSheet(2) } }
            return
        }
        for (i in 0..3) if (x >= ctlX[i] - dp(3) && x <= ctlX[i] + cs + dp(3)) {
            tick(); ctlE[i] = .8f
            when (i) { 0 -> go(Mode.PANEL); 1 -> go(if (mode == Mode.FULL) Mode.ONE else Mode.FULL); 2 -> startVoice(); else -> host.openSheet(0) }
            return
        }
        pills.firstOrNull { x >= it.x - dp(3) && x <= it.x + it.w + dp(3) }?.let { tick(); it.act() }
    }

    private fun startVoice() { go(Mode.VOICE); amp = 0f; loudness = .2f; if (!host.voice(true)) go(Mode.PANEL) }

    private fun drag(g: Grab, ax: Float, ay: Float) {
        val dx = ax - g.px; val dy = ay - g.py; val o = g.o; val l = limits(mode); val k = g.kind; val e = dp(4); g.moved = max(g.moved, hypot(dx, dy))
        if (k == "move") { val slack = if (mode == Mode.PANEL) dp(28) else -e; r.x = (o.x + dx).coerceIn(-slack, max(-slack, sw - o.w + slack)); r.y = (o.y + dy).coerceIn(dp(6), max(dp(6), sh - o.h - e)) }
        else if (g.moved > dp(5)) {
            if ('e' in k) r.w = (o.w + dx).coerceIn(l[0], max(l[0], min(l[1], sw - e - o.x)))
            if ('w' in k) { r.w = (o.w - dx).coerceIn(l[0], max(l[0], min(l[1], o.x + o.w - e))); r.x = o.x + o.w - r.w }
            if ('s' in k) r.h = (o.h + dy).coerceIn(l[2], max(l[2], min(l[3], sh - e - o.y)))
            if ('n' in k) { r.h = (o.h - dy).coerceIn(l[2], max(l[2], min(l[3], o.y + o.h - dp(6)))); r.y = o.y + o.h - r.h }
            layoutKeys()
        }
        t.x = r.x; t.y = r.y; t.w = r.w; t.h = r.h; wake()
    }

    private fun drop(g: Grab, ax: Float, ay: Float) {
        grab = null
        if (g.moved <= dp(5)) { // a tap on an invisible edge still counts for the button under it
            r.x = g.o.x; r.y = g.o.y; val x = (ax - r.x).coerceIn(0f, r.w); val y = (ay - r.y).coerceIn(0f, r.h)
            if (typing && y >= top - dp(4)) { down(g.id + 1000, r.x + x.coerceIn(dp(18), r.w - dp(18)), r.y + y.coerceIn(top + dp(5), r.h - dp(18))); finish(g.id + 1000) } else tapButton(x, y)
            return
        }
        if (mode == Mode.PANEL && g.kind == "move") {
            val side = r.x + r.w / 2 < sw / 2
            if (r.x < -dp(8) || r.x + r.w > sw + dp(8)) { Look.left = side; remember(dp(8)); go(Mode.NUB); return }
            if (side != Look.left) Look.left = side
        }
        remember(null); go(mode); suggest()
    }

    private fun remember(side: Float?) {
        var by = sh - r.y - r.h; if (typing && by < dp(26)) by = dp(4)
        val s = side ?: (if (Look.left) r.x else sw - r.x - r.w).coerceAtLeast(dp(4))
        Look.setBox(screenKey() + mode, floatArrayOf(r.w / d, r.h / d, s / d, by / d))
    }

    init { isHapticFeedbackEnabled = true; contentDescription = "Glass Keyboard"; relook() }

    companion object {
        private const val GLOWS = 20
        private const val LIFE = 820L
        private val NAMES = arrayOf("Voice", "Full keyboard", "One-handed", "Settings")
        private val SYM1 = listOf("1234567890", "@#$%&-+()/", "*\"':;!?")
        private val SYM2 = listOf("~`|•√π÷×§°", "£€¥^={}[]\\", "_<>¢©™¿")
    }
}
