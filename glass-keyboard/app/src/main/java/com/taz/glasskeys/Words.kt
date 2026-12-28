package com.taz.glasskeys

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max

/** Swipe recognition, suggestions and autocorrect. Plain Kotlin, so it can be tested off the phone. */
class Words(list: List<String>, private val learned: MutableSet<String> = HashSet()) {

    private class Entry(val word: String, val letters: String, val rank: Double) {
        var shape: Shape? = null
    }

    class Shape(val x: FloatArray, val y: FloatArray, val length: Float)

    private val words = list
    private val known = HashSet(list)
    private val byEnds = HashMap<String, ArrayList<Entry>>()
    private val fixes = HashMap<String, String>()

    init {
        list.forEachIndexed { i, w ->
            val s = w.replace("'", "")
            if (s.length > 1) byEnds.getOrPut("${s.first()}${s.last()}") { ArrayList() }.add(Entry(w, s, ln(i + 12.0)))
            if (s != w && s !in known && s !in fixes) fixes[s] = w
        }
        fixes["i"] = "I"; fixes["im"] = "I'm"; fixes["ive"] = "I've"
        for (w in PROPER) fixes[w] = w.replaceFirstChar { it.uppercase() }
        for (w in listOf("i'm", "i'll", "i've", "i'd")) fixes[w] = "I" + w.drop(1)
    }

    fun isKnown(w: String) = w.lowercase() in known || w.lowercase() in learned || w.lowercase() in fixes

    /** Spelling as it should appear, such as I'm or Monday. */
    fun proper(w: String): String = fixes[w] ?: w

    /** Points are in key units: x 0..10 across, y 0..3 down the letter rows. */
    fun decode(px: FloatArray, py: FloatArray, n: Int): List<String> {
        if (n < 3) return emptyList()
        val p = resample(px, py, n)
        val starts = near(p.x[0], p.y[0]); val ends = near(p.x[N - 1], p.y[N - 1])
        val top = ArrayList<Pair<Double, String>>()
        for ((c1, d1) in starts) for ((c2, d2) in ends) {
            for (e in byEnds["$c1$c2"] ?: continue) {
                val t = e.shape ?: shapeOf(e.letters).also { e.shape = it }
                val dl = abs(t.length - p.length)
                if (dl > 1.3f + .34f * max(t.length, p.length)) continue
                var s = 0.0; var m = 0.0
                for (i in 0 until N) {
                    val q = hypot(p.x[i] - t.x[i], (p.y[i] - t.y[i]) * 1.1f).toDouble()
                    s += q; if (q > m) m = q
                    if (s > N * 1.5) break
                }
                s /= N
                top.add(Pair(s * s * 9 + s * 2.2 + m * .55 + (d1 + d2) * .55 + dl * .16 + e.rank * .42, e.word))
            }
        }
        top.sortBy { it.first }
        return top.take(4).map { proper(it.second) }
    }

    private fun near(x: Float, y: Float) = POS.mapNotNull { (c, q) ->
        val d = hypot(q[0] - x, (q[1] - y) * 1.15f)
        if (d < 1.45f) Pair(c, d) else null
    }

    private fun shapeOf(s: String): Shape {
        val x = FloatArray(s.length) { POS.getValue(s[it])[0] }; val y = FloatArray(s.length) { POS.getValue(s[it])[1] }
        return resample(x, y, s.length)
    }

    private fun resample(x: FloatArray, y: FloatArray, n: Int): Shape {
        val d = FloatArray(n)
        for (i in 1 until n) d[i] = d[i - 1] + hypot(x[i] - x[i - 1], y[i] - y[i - 1])
        val len = d[n - 1]; val ox = FloatArray(N); val oy = FloatArray(N); var j = 0
        for (i in 0 until N) {
            val t = len * i / (N - 1)
            while (j < n - 2 && d[j + 1] < t) j++
            val k = minOf(j + 1, n - 1); val seg = d[k] - d[j]
            val f = if (seg > 0) ((t - d[j]) / seg).coerceIn(0f, 1f) else 0f
            ox[i] = x[j] + (x[k] - x[j]) * f; oy[i] = y[j] + (y[k] - y[j]) * f
        }
        return Shape(ox, oy, len)
    }

    /** What was typed first, then completions, then likely fixes. */
    fun suggest(typed: String): List<String> {
        val l = typed.lowercase(); val out = LinkedHashSet<String>()
        fixes[l]?.let { out.add(it) }
        for (w in learned) if (out.size < 2 && w.startsWith(l)) out.add(w)
        for (w in words) { if (out.size >= 4) break; if (w.startsWith(l)) out.add(proper(w)) }
        if (out.size < 3 && l.length > 2) correction(l)?.let { out.add(it) }
        val first = if (isKnown(l) && l !in fixes) l else null
        return (listOfNotNull(first ?: typed) + out).distinctBy { it }.take(4)
    }

    /** A replacement for a finished word, or null to leave it alone. */
    fun autocorrect(typed: String): String? {
        val l = typed.lowercase()
        if (l in learned) return null
        fixes[l]?.let { return if (it == typed) null else it }
        if (l.length < 3 || l in known || typed.drop(1).any { it.isUpperCase() }) return null
        return correction(l)
    }

    private fun correction(l: String): String? {
        var best: String? = null; var score = 1e9
        for ((i, w) in words.withIndex()) {
            if (abs(w.length - l.length) > 1 || i > 15000) continue
            val c = slip(l, w); if (c < 0) continue
            val s = c + ln(i + 12.0) * .42 + if (w[0] != l[0] && !(w.length == l.length && w[0] == l[1] && w[1] == l[0])) 1.2 else 0.0
            if (s < score) { score = s; best = w }
        }
        return best?.let { proper(it) }
    }

    /** Cost of one slip between what was typed and a word, or -1 when they are further apart. */
    private fun slip(a: String, b: String): Double {
        var i = 0; while (i < a.length && i < b.length && a[i] == b[i]) i++
        if (a.length == b.length) {
            if (i == a.length) return 0.0
            if (a.regionMatches(i + 1, b, i + 1, a.length - i - 1)) return if (beside(a[i], b[i])) .5 else 2.2
            if (i + 1 < a.length && a[i] == b[i + 1] && a[i + 1] == b[i] && a.regionMatches(i + 2, b, i + 2, a.length - i - 2)) return .4
            return -1.0
        }
        return if (a.length < b.length) { if (a.regionMatches(i, b, i + 1, a.length - i)) (if (i > 0 && b[i] == b[i - 1]) .4 else 1.0) else -1.0 }
        else if (a.regionMatches(i + 1, b, i, b.length - i)) (if (i > 0 && a[i] == a[i - 1]) .4 else 1.0) else -1.0
    }

    private fun beside(a: Char, b: Char): Boolean {
        val p = POS[a] ?: return false; val q = POS[b] ?: return false
        return hypot(p[0] - q[0], p[1] - q[1]) < 1.3f
    }

    companion object {
        private const val N = 36
        val ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        val POS: Map<Char, FloatArray> = HashMap<Char, FloatArray>().apply {
            ROWS.forEachIndexed { j, r -> r.forEachIndexed { i, c -> put(c, floatArrayOf(i + floatArrayOf(.5f, 1f, 2f)[j], j + .5f)) } }
        }
        private val PROPER = ("monday tuesday wednesday thursday friday saturday sunday january february april june july august " +
            "september october november december english american christmas").split(" ")
    }
}
