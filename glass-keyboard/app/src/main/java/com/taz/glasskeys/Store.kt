package com.taz.glasskeys

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Everything adjustable, saved as soon as it changes. */
object Look {
    lateinit var prefs: SharedPreferences
        private set

    fun init(c: Context) {
        if (!::prefs.isInitialized) prefs = c.applicationContext.getSharedPreferences("look", Context.MODE_PRIVATE)
    }

    private fun num(k: String, d: Int) = prefs.getInt(k, d)
    private fun put(k: String, v: Int) = prefs.edit().putInt(k, v).apply()
    private fun flag(k: String, d: Boolean) = prefs.getBoolean(k, d)
    private fun put(k: String, v: Boolean) = prefs.edit().putBoolean(k, v).apply()

    var clear: Int get() = num("clear", 92); set(v) = put("clear", v)
    var edge: Int get() = num("edge", 100); set(v) = put("edge", v)
    var size: Int get() = num("size", 100); set(v) = put("size", v)
    var glow: Int get() = num("glow", 100); set(v) = put("glow", v)
    var hue: Int get() = num("hue", 0); set(v) = put("hue", v)
    /** 0 follows the phone's light or dark mode, 1 light letters, 2 dark letters. */
    var ink: Int get() = num("ink", 0); set(v) = put("ink", v)
    var left: Boolean get() = flag("left", false); set(v) = put("left", v)
    var numbers: Boolean get() = flag("numbers", false); set(v) = put("numbers", v)
    var buzz: Boolean get() = flag("buzz", true); set(v) = put("buzz", v)
    var correct: Boolean get() = flag("correct", true); set(v) = put("correct", v)
    var skipSecret: Boolean get() = flag("skipSecret", true); set(v) = put("skipSecret", v)
    var tapOnly: Boolean get() = flag("tapOnly", true); set(v) = put("tapOnly", v)
    var seen: Boolean get() = flag("seen", false); set(v) = put("seen", v)

    /** Width, height, gap from the side and gap from the bottom, in dp. */
    fun box(key: String): FloatArray? = prefs.getString("box_$key", null)?.split(",")?.mapNotNull { it.toFloatOrNull() }
        ?.takeIf { it.size == 4 }?.toFloatArray()

    fun setBox(key: String, v: FloatArray) = prefs.edit().putString("box_$key", v.joinToString(",")).apply()

    fun learned(): MutableSet<String> = HashSet(prefs.getStringSet("learned", emptySet())!!)
    fun setLearned(s: Set<String>) = prefs.edit().putStringSet("learned", HashSet(s)).apply()

    fun reset() {
        val e = prefs.edit()
        for (k in prefs.all.keys) if (k.startsWith("box_") || k in listOf("clear", "edge", "size", "glow", "hue", "ink", "left", "numbers")) e.remove(k)
        e.apply()
    }

    val HUES = arrayOf(
        intArrayOf(0xFF6254, 0xFFAA42, 0xFFE26E, 0x68ECB2, 0x3ED0FF, 0x7096FF, 0xE284FF),
        intArrayOf(0xFF5636, 0xFFB05C), intArrayOf(0x46C4FF, 0xB0F0FF), intArrayOf(0x3CE28C, 0xCEFF96),
        intArrayOf(0xFF548C, 0xFFB0BE), intArrayOf(0xFFFFFF, 0xFFF4E2),
    )
    val HUE_NAMES = arrayOf("Prism", "Ember", "Ice", "Leaf", "Rose", "White")

    fun hueAt(t: Float): Int {
        val a = HUES[hue.coerceIn(0, HUES.size - 1)]; val p = t.coerceIn(0f, 1f) * (a.size - 1)
        val i = minOf(a.size - 2, p.toInt()); return mix(a[i], a[i + 1], p - i)
    }

    fun mix(a: Int, b: Int, f: Float): Int {
        fun ch(s: Int): Int { val x = a shr s and 255; val y = b shr s and 255; return (x + (y - x) * f).toInt().coerceIn(0, 255) shl s }
        return ch(16) or ch(8) or ch(0)
    }
}

class Clip(val id: Long, val text: String, val at: Long)

/** The notes database behind Clips. A row leaves only when it is deleted by hand. */
class ClipStore private constructor(c: Context) : SQLiteOpenHelper(c, "clips.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE clips(id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, at INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX clips_at ON clips(at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) {}

    fun list(find: String = "", limit: Int = 200): List<Clip> {
        val out = ArrayList<Clip>(); val f = find.trim()
        val q = f.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        // Very long clips are cut only for display in the list; full() reads the whole text.
        readableDatabase.rawQuery(
            "SELECT id, substr(text,1,400), at FROM clips" + (if (f.isEmpty()) "" else " WHERE text LIKE ? ESCAPE '\\'") + " ORDER BY at DESC, id DESC LIMIT $limit",
            if (f.isEmpty()) null else arrayOf("%$q%"),
        ).use { while (it.moveToNext()) out.add(Clip(it.getLong(0), it.getString(1), it.getLong(2))) }
        return out
    }

    fun full(id: Long): String? = readableDatabase.rawQuery("SELECT text FROM clips WHERE id=?", arrayOf("$id")).use { if (it.moveToFirst()) it.getString(0) else null }

    /** Copying the same thing again moves it to the top. Returns false when it is already there. */
    fun add(text: String): Boolean {
        val t = text.trim(); if (t.isEmpty() || t.length > 500_000) return false
        val db = writableDatabase; db.beginTransaction()
        try {
            val top = db.rawQuery("SELECT text FROM clips ORDER BY at DESC, id DESC LIMIT 1", null).use { if (it.moveToFirst()) it.getString(0) else null }
            if (top == t) return false
            db.delete("clips", "text=?", arrayOf(t))
            db.insertOrThrow("clips", null, ContentValues().apply { put("text", t); put("at", System.currentTimeMillis()) })
            db.setTransactionSuccessful(); return true
        } finally { db.endTransaction() }
    }

    fun restore(text: String, at: Long) { writableDatabase.insertOrThrow("clips", null, ContentValues().apply { put("text", text); put("at", at) }) }
    fun edit(id: Long, text: String) { writableDatabase.update("clips", ContentValues().apply { put("text", text.trim()) }, "id=?", arrayOf("$id")) }
    fun delete(id: Long) { writableDatabase.delete("clips", "id=?", arrayOf("$id")) }

    companion object {
        @Volatile private var one: ClipStore? = null
        fun get(c: Context): ClipStore = one ?: synchronized(this) { one ?: ClipStore(c.applicationContext).also { one = it } }
    }
}
