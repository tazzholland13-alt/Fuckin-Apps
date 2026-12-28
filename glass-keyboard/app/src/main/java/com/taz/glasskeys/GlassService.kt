package com.taz.glasskeys

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Region
import android.graphics.drawable.ColorDrawable
import android.icu.text.BreakIterator
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class GlassService : InputMethodService(), Host, Sheet.Actions {
    private var root: FrameLayout? = null
    private var board: Board? = null
    private var sheet: Sheet? = null
    private var words: Words? = null
    private var local: LocalText? = null
    private var back: Mode? = null
    private var shown = false
    private var resume: Mode? = null; private var resumeAt = 0L; private var resumeIn: String? = null
    private var waiting = false; private var leaving = false
    private var tapAt = 0L; private var turnedAwayAt = 0L
    private val goNow = Runnable { leaving = false; if (waiting) turnedAwayAt = SystemClock.uptimeMillis(); requestHideSelf(0) }
    private val goSoon = Runnable { leave() }
    private lateinit var store: ClipStore
    private lateinit var clipboard: ClipboardManager
    private val main = Handler(Looper.getMainLooper())
    private val onCopy = ClipboardManager.OnPrimaryClipChangedListener { keepCopy(true) }
    private val learned by lazy { Look.learned() }
    private var newest: String? = null

    private var phraseLead: String? = null; private var phraseCaps = false
    private val voice by lazy {
        VoiceInput(this, { s, done -> hear(s, done) }, { board?.loudness = it }) { why ->
            currentInputConnection?.finishComposingText(); phraseLead = null
            if (board?.mode == Mode.VOICE) board?.go(Mode.PANEL); why?.let { board?.say(it, 2600) }
        }
    }

    override fun onCreate() {
        super.onCreate(); Look.init(this); store = ClipStore.get(this); newest = store.list(limit = 1).firstOrNull()?.let { store.full(it.id) }
        clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager; clipboard.addPrimaryClipChangedListener(onCopy)
        thread(name = "words") { val w = Words(assets.open("words.txt").bufferedReader().use { it.readText() }.trim().split(' '), learned); main.post { words = w; board?.let { it.words = w; it.suggest() } } }
    }

    override fun onDestroy() { clipboard.removePrimaryClipChangedListener(onCopy); voice.stop(); super.onDestroy() }

    // ---------- the window: full height and clear, with touches passing through everywhere but the buttons ----------
    override fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        win.setLayout(MATCH_PARENT, MATCH_PARENT); win.addFlags(WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)
        // Android says only that a touch landed elsewhere, not where, so stay() cancels this if it was the text box itself.
        win.decorView.setOnTouchListener { _, e ->
            val b = board
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE && Look.tapOnly && b != null && b.started && (b.mode == Mode.PANEL || b.mode == Mode.NUB)) { stay(); main.postDelayed(goSoon, 450) }
            false
        }
    }

    // ---------- coming and going ----------
    private fun leave() { leaving = true; board?.slideOut(); main.postDelayed(goNow, 170) }

    /** The text box is still in use, so don't leave. */
    private fun stay() { main.removeCallbacks(goSoon); main.removeCallbacks(goNow); if (leaving) { leaving = false; board?.let { it.go(it.mode) } } }

    /** A finger or pen touched the text box: the only thing that brings the buttons up. */
    private fun tapped() { tapAt = SystemClock.uptimeMillis(); stay(); if (waiting) { waiting = false; shown = true; board?.arrive(); regionChanged() } }

    /** True unless Android says for certain that an app opened this text box by itself. */
    private fun byHand(i: EditorInfo): Boolean {
        val now = SystemClock.uptimeMillis()
        return !Look.tapOnly || Build.VERSION.SDK_INT < 34 || i.initialToolType != MotionEvent.TOOL_TYPE_UNKNOWN || now - tapAt < 1000 ||
            // Safety net: if the same text box asks again after being turned away, someone is tapping it.
            turnedAwayAt != 0L && now - turnedAwayAt > 700
    }

    override fun onStartInput(info: EditorInfo?, restarting: Boolean) { super.onStartInput(info, restarting); if (!restarting) turnedAwayAt = 0L }

    override fun onUpdateEditorToolType(toolType: Int) { super.onUpdateEditorToolType(toolType); if (toolType != MotionEvent.TOOL_TYPE_UNKNOWN) tapped() }
    @Deprecated("Older text boxes still report taps this way")
    override fun onViewClicked(focusChanged: Boolean) { tapped() }
    override fun onShowInputRequested(flags: Int, configChange: Boolean): Boolean { if (!waiting) stay(); return super.onShowInputRequested(flags, configChange) }

    override fun onEvaluateFullscreenMode() = false

    @SuppressLint("InflateParams")
    override fun onCreateInputView(): View {
        val b = Board(this, this); val s = Sheet(this, this).apply { visibility = View.GONE }
        resume = if (shown) board?.mode else null; resumeAt = SystemClock.uptimeMillis(); resumeIn = currentInputEditorInfo?.packageName; board?.leave()
        b.words = words; b.learnedSet = learned; board = b; sheet = s; local = null
        window.window?.apply { setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); setFormat(PixelFormat.TRANSLUCENT); isNavigationBarContrastEnforced = false }
        root = object : FrameLayout(this) {
            // Asks for all the height on offer, so the buttons can sit anywhere on the screen.
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) h else MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(h), MeasureSpec.EXACTLY))
        }.apply { addView(b, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)); addView(s, FrameLayout.LayoutParams(0, 0)) }
        return root!!
    }

    override fun onComputeInsets(o: Insets) {
        val r = root; val b = board; val full = window.window?.decorView?.height ?: 0
        if (r == null || b == null) { super.onComputeInsets(o); return }
        val at = IntArray(2); r.getLocationInWindow(at)
        val y = b.contentTop()?.let { min(full, at[1] + it) } ?: full
        o.contentTopInsets = y; o.visibleTopInsets = y; o.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        val a = Rect(); if (b.started) { b.touchArea(a); a.offset(at[0], at[1]) }; o.touchableRegion.set(a)
        sheet?.takeIf { it.visibility == View.VISIBLE }?.let { s -> val p = s.layoutParams as FrameLayout.LayoutParams; val q = Rect(p.leftMargin, p.topMargin, p.leftMargin + p.width, p.topMargin + p.height); q.offset(at[0], at[1]); o.touchableRegion.op(q, Region.Op.UNION) }
    }

    override fun regionChanged() { if (sheet?.visibility == View.VISIBLE) placeSheet(); root?.requestLayout(); root?.invalidate(); board?.report() }

    // ---------- starting and stopping ----------
    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting); val b = board ?: return
        // Focus moved to something that isn't a text box. The short wait covers apps that drop focus for a moment.
        if (Look.tapOnly && b.started && !restarting && info.inputType == InputType.TYPE_NULL) { stay(); main.postDelayed(goSoon, 180); return }
        stay()
        val type = info.inputType; val cls = type and InputType.TYPE_MASK_CLASS; val kind = type and InputType.TYPE_MASK_VARIATION
        val text = cls == InputType.TYPE_CLASS_TEXT
        val secret = text && kind in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) || cls == InputType.TYPE_CLASS_NUMBER && kind == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        val numeric = cls in listOf(InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME)
        b.plain = secret || !text
        b.extraKey = when { text && kind in listOf(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS) -> '@'; text && kind == InputType.TYPE_TEXT_VARIATION_URI -> '/'; else -> ',' }
        b.enterIcon = if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) R.drawable.ic_enter else when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEND -> R.drawable.ic_send; EditorInfo.IME_ACTION_SEARCH -> R.drawable.ic_find; EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT -> R.drawable.ic_next; EditorInfo.IME_ACTION_DONE -> R.drawable.ic_done; else -> R.drawable.ic_enter }
        b.darkApp = info.privateImeOptions == "com.taz.glasskeys.dark"
        // Carry on only if this is the same app moments after a fold, not whatever opens next.
        val carry = resume?.takeIf { SystemClock.uptimeMillis() - resumeAt < 3000 && info.packageName == resumeIn }; resume = null
        if (!b.started) { b.freshField(numeric); if (shown && carry != null) b.resume(carry) else if (byHand(info)) { waiting = false; shown = true; b.arrive() } else { shown = false; waiting = true; main.postDelayed(goNow, 300) } } else if (!restarting) { closeSheet(); b.freshField(numeric) }
        keepCopy(false); regionChanged()
    }

    override fun onFinishInputView(finishing: Boolean) { super.onFinishInputView(finishing); voice.stop(); phraseLead = null }
    override fun onWindowHidden() { super.onWindowHidden(); shown = false; waiting = false; leaving = false; main.removeCallbacks(goSoon); main.removeCallbacks(goNow); hideSheet(); back = null; board?.leave() }
    override fun onUpdateSelection(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int) { super.onUpdateSelection(a, b, c, d, e, f); if (!waiting) stay(); if (local == null) board?.cursorMoved() }
    override fun onKeyDown(code: Int, e: KeyEvent): Boolean { if (code == KeyEvent.KEYCODE_BACK && sheet?.visibility == View.VISIBLE) { closeSheet(); return true }; return super.onKeyDown(code, e) }

    // ---------- clips ----------
    /** Android lets only the chosen keyboard and the app in front read copies, which is why this lives here. */
    private fun keepCopy(announce: Boolean) {
        val clip = try { clipboard.primaryClip } catch (e: SecurityException) { null } ?: return
        if (clip.itemCount == 0 || Look.skipSecret && clip.description?.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true) return
        val s = clip.getItemAt(0).let { it.text?.toString() ?: it.uri?.takeIf { u -> u.scheme == "http" || u.scheme == "https" }?.toString() }?.trim()
        if (s.isNullOrEmpty() || s == newest && !announce) return
        // A copy that was deleted by hand should not come back just because it is still on the clipboard.
        val stamp = clip.description?.timestamp ?: 0L
        if (!announce && stamp != 0L && stamp <= Look.prefs.getLong("lastCopy", 0L)) return
        Look.prefs.edit().putLong("lastCopy", stamp).apply()
        val added = store.add(s); newest = s
        if (added && shown) { board?.say("Saved to Clips"); board?.flashClips(); board?.suggest(); sheet?.refresh() }
    }

    override fun latestClip(): String? = store.list(limit = 1).firstOrNull()?.let { store.full(it.id) }

    // ---------- the sheet ----------
    override fun openSheet(tab: Int) {
        val s = sheet ?: return; if (s.visibility == View.VISIBLE && s.tab == tab) { closeSheet(); return }
        val night = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        s.open(tab, Look.ink == 2 || Look.ink == 0 && !night && board?.darkApp != true); s.visibility = View.VISIBLE; regionChanged()
    }

    private fun placeSheet() {
        val s = sheet ?: return; val r = root ?: return; val t = board?.target() ?: return; val d = resources.displayMetrics.density
        val w = min(r.width - 12 * d, 440 * d); val above = t.top - 18 * d; val h: Float; val y: Float
        if (above >= 200 * d) { h = min(430 * d, above); y = t.top - 10 * d - h } else { h = min(300 * d, r.height * .5f); y = if (t.top > r.height / 2) 8 * d else min(t.bottom + 10 * d, r.height - h - 8 * d) }
        val x = if (Look.left) 6 * d else r.width - 6 * d - w
        s.layoutParams = (s.layoutParams as FrameLayout.LayoutParams).apply { width = w.toInt(); height = max(1, h.toInt()); leftMargin = x.toInt(); topMargin = max(0, y.toInt()) }
    }

    private fun hideSheet() { local = null; sheet?.visibility = View.GONE }
    override fun closeSheet() { if (sheet?.visibility != View.VISIBLE) return; hideSheet(); root?.requestLayout(); board?.autoShift(); board?.suggest() }
    override fun typeInto(t: LocalText?) { local = t; board?.autoShift(); board?.suggest() }
    override fun relook() { board?.relook(); if (sheet?.visibility == View.VISIBLE) placeSheet() }
    override fun paste(s: String) {
        if (s.startsWith("\u0000")) { commit(s.drop(1)); return } // emoji: stay open for more
        closeSheet(); commit(s); board?.autoShift(); board?.suggest()
    }

    // ---------- typing ----------
    override fun before(n: Int): String = local?.before(n) ?: currentInputConnection?.getTextBeforeCursor(n, 0)?.toString().orEmpty()
    override fun commit(s: String) { local?.let { it.insert(s); return }; currentInputConnection?.commitText(s, 1) }
    override fun replace(n: Int, s: String) {
        local?.let { if (n > 0) it.cut(n); if (s.isNotEmpty()) it.insert(s); return }
        val ic = currentInputConnection ?: return; ic.beginBatchEdit(); if (n > 0) ic.deleteSurroundingText(n, 0); if (s.isNotEmpty()) ic.commitText(s, 1); ic.endBatchEdit()
    }

    /** Removes one whole character, so an emoji goes in one press. */
    private fun lastSize(s: String): Int { if (s.isEmpty()) return 0; val i = BreakIterator.getCharacterInstance(); i.setText(s); i.last(); val p = i.previous(); return if (p == BreakIterator.DONE) 1 else s.length - p }
    override fun backspace() {
        local?.let { it.cut(lastSize(it.before(24))); return }
        val ic = currentInputConnection ?: return
        if (!ic.getSelectedText(0).isNullOrEmpty()) { ic.commitText("", 1); return }
        val n = lastSize(ic.getTextBeforeCursor(24, 0)?.toString().orEmpty()); if (n == 0) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) else ic.deleteSurroundingText(n, 0)
    }

    override fun enter() {
        local?.let { if (it.lines) it.insert("\n") else it.done(); return }
        val ic = currentInputConnection ?: return; val i = currentInputEditorInfo ?: return; val act = i.imeOptions and EditorInfo.IME_MASK_ACTION
        when {
            i.actionLabel != null && i.actionId != 0 -> ic.performEditorAction(i.actionId)
            i.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0 && act != EditorInfo.IME_ACTION_NONE && act != EditorInfo.IME_ACTION_UNSPECIFIED -> ic.performEditorAction(act)
            i.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0 -> ic.commitText("\n", 1)
            else -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
    }

    override fun capsNow(): Boolean {
        local?.let { val b = it.before(3); return it.lines && (b.isEmpty() || b.last() == '\n' || Regex("[.!?]\\s+$").containsMatchIn(b)) }
        val i = currentInputEditorInfo ?: return false; return i.inputType != 0 && (currentInputConnection?.getCursorCapsMode(i.inputType) ?: 0) != 0
    }

    override fun moveCursor(by: Int) { local?.let { it.move(by); return }; repeat(min(12, abs(by))) { sendDownUpKeyEvents(if (by < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT) } }

    // ---------- voice ----------
    override fun voice(on: Boolean): Boolean {
        if (!on) { voice.stop(); currentInputConnection?.finishComposingText(); phraseLead = null; return true }
        closeSheet()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(this, SetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("mic", true)); return false
        }
        phraseLead = null; return voice.start()
    }

    private fun hear(s: String, done: Boolean) {
        val ic = currentInputConnection ?: return
        if (phraseLead == null) { val b = before(2); phraseLead = if (b.isNotEmpty() && !b.last().isWhitespace()) " " else ""; phraseCaps = capsNow() || Regex("[.!?]\\s*$").containsMatchIn(b) }
        val t = phraseLead + if (phraseCaps) s.replaceFirstChar { it.uppercase() } else s
        if (done) { ic.commitText(t, 1); phraseLead = null } else ic.setComposingText(t, 1)
    }
}
