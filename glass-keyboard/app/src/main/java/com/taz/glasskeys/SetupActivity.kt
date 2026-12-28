package com.taz.glasskeys

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView

/** Turning the keyboard on, a box to try it in, and its settings. */
class SetupActivity : Activity() {
    private lateinit var k: Kit
    private lateinit var steps: LinearLayout
    private lateinit var settings: LinearLayout
    private lateinit var page: LinearLayout
    private val imm get() = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); Look.init(this); k = Kit(this, -1, 0xFF0B2127.toInt())
        val col = k.column().also { page = it }.apply { setPadding(k.dp(22), k.dp(26), k.dp(22), k.dp(40)) }
        col.addView(k.label("Glass Keyboard", 34f, true)); steps = k.column(); col.addView(steps, k.size(-1, -2))
        col.addView(EditText(this).apply {
            hint = "Try it here"; textSize = 18f; setTextColor(-1); setHintTextColor(k.fade(.7f)); background = k.pill(0xFF06181E.toInt(), 22f); setPadding(k.dp(20), k.dp(16), k.dp(20), k.dp(16)); minLines = 2; gravity = Gravity.TOP; id = View.generateViewId()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; contentDescription = "Try it here"; privateImeOptions = "com.taz.glasskeys.dark"
        }, k.size(-1, -2).apply { topMargin = k.dp(18); bottomMargin = k.dp(26) })
        col.addView(k.label("Settings", 22f, true)); settings = k.column(); col.addView(settings, k.size(-1, -2)); fill()
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false; addView(LinearLayout(context).apply { gravity = Gravity.CENTER_HORIZONTAL; addView(col, k.size(wide(), -2)) }) }
        scroll.setOnApplyWindowInsetsListener { v, i -> val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout()); v.setPadding(s.left, s.top, s.right, s.bottom); WindowInsets.CONSUMED }
        setContentView(scroll); if (intent.getBooleanExtra("mic", false)) askMic()
    }

    private fun wide() = minOf(resources.displayMetrics.widthPixels, k.dp(560))
    /** Folding keeps this screen, its text box and the keyboard as they were. */
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); page.layoutParams = page.layoutParams.apply { width = wide() } }

    private fun fill() { settings.removeAllViews(); settings.addView(SettingsPane.build(k, { }, { fill() })) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (i.getBooleanExtra("mic", false)) askMic() }
    override fun onResume() { super.onResume(); show() }
    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) show() }
    override fun onRequestPermissionsResult(r: Int, p: Array<out String>, g: IntArray) { super.onRequestPermissionsResult(r, p, g); show() }

    private fun mic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    private fun askMic() {
        if (mic()) return
        if (Look.prefs.getBoolean("askedMic", false) && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        else { Look.prefs.edit().putBoolean("askedMic", true).apply(); requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) }
    }

    private fun show() {
        val on = imm.enabledInputMethodList.any { it.packageName == packageName }
        val chosen = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith("$packageName/") == true
        steps.removeAllViews()
        fun step(name: String, about: String, done: Boolean, button: String, act: () -> Unit) {
            val words = k.column().apply { addView(k.label(name, 17f, true)); addView(k.label(about, 14f, false, .8f).apply { setPadding(0, k.dp(3), k.dp(12), 0) }) }
            steps.addView(k.row().apply { setPadding(0, k.dp(18), 0, 0); addView(words, k.size(0, -2, 1f)); addView(if (done) k.icon(R.drawable.ic_done, "Done") { act() } else k.button(button, true) { act() }, k.size(-2, k.dp(44))) }, k.size(-1, -2))
        }
        step("Turn it on", "Switch on Glass Keyboard in your phone's keyboard list.", on, "Open list") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        step("Make it your keyboard", "Pick Glass Keyboard. Clips can only save copies while it's chosen.", chosen, "Choose") { imm.showInputMethodPicker() }
        step("Allow the microphone", "Only needed for voice typing.", mic(), "Allow") { askMic() }
    }
}
