package com.example.fitdash

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/*
 * Finding the answer in whatever an AI app's copy button puts on the clipboard: Markdown fences, a friendly sentence before and after, curly quotes,
 * characters that can't be seen, a comma too many. All of that is taken care of without asking. Repairs that could change what was meant are only
 * made by "Sanitize & Retry", and numbers are never filled in.
 */

/** Why an answer couldn't be used, in words that can be shown and sent back to the AI. */
open class MealProblem(message: String) : IOException(message)
/** The answer is fine, but there was nothing to eat in the photo. */
class NoFood(message: String) : MealProblem(message)

private val invisible = Regex("[\uFEFF\u200B-\u200F\u202A-\u202E\u2060-\u2064\u00AD]")
private val oddSpaces = Regex("[\u00A0\u2000-\u200A\u202F\u205F\u3000]")
private const val DOUBLE = "\"“”„‟″«»＂"
private const val SINGLE = "'‘’‚‛`"

/** Without characters that can't be seen, with plain spaces, and with quotes that were escaped once too often made normal. */
fun visibleText(text: String): String {
    var s = text.replace(invisible, "").replace(oddSpaces, " ")
    if ('"' !in s && "&quot;" in s) s = s.replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
    // {\"name\": ...} is JSON that was put inside a string on the way
    if (Regex("[{\\[]\\s*\\\\+\"").containsMatchIn(s)) s = s.replace(Regex("\\\\+n"), " ").replace(Regex("\\\\+\""), "\"")
    return s
}

/** Complete JSON values found in a text, and what could be saved of one that stops partway. */
private class Blocks(val whole: List<String>, val stopped: Boolean, val saved: String?)

/** A place where everything before it is complete, with the brackets still open there. */
private class Cut(val at: Int, val open: String)

/**
 * Copies one JSON value into strict JSON, from its first bracket to the one that closes it. Strings are followed closely, so brackets, commas and
 * quotes inside them don't count. With `loose` it also takes names without quotes and missing commas.
 */
private class JsonCopy(private val s: String, private val from: Int, private val loose: Boolean) {
    private val out = StringBuilder()
    private val open = StringBuilder()
    private var i = from
    private var cut: Cut? = null
    var end = from
        private set
    val text get() = out.toString()

    private fun next(at: Int): Char? { var k = at; while (k < s.length && s[k].isWhitespace()) k++; return s.getOrNull(k) }
    private fun last(): Char? = out.lastOrNull { !it.isWhitespace() }
    /** Another value right after one that ended needs a comma. */
    private fun separate() { if (loose && last().let { it != null && it !in "{[:," }) out.append(',') }

    /** False when the text ends before the value does. */
    fun run(): Boolean {
        while (i < s.length) {
            val c = s[i]
            when {
                c in DOUBLE || c in SINGLE -> { separate(); if (!string(c)) return false }
                c == '{' || c == '[' -> { separate(); out.append(c); open.append(c); i++ }
                c == '}' || c == ']' -> {
                    val k = out.indexOfLast { !it.isWhitespace() }
                    if (k >= 0 && out[k] == ',') out.deleteCharAt(k)
                    out.append(c); i++
                    if (open.isNotEmpty()) open.deleteCharAt(open.lastIndex)
                    if (open.isEmpty()) { end = i; return true }
                    // The outermost list with something finished in it is where an answer that stops can be cut
                    if (open.last() == '[' && (cut == null || open.length <= cut!!.open.length)) cut = Cut(out.length, open.toString())
                }
                c == '/' && s.getOrNull(i + 1) == '/' -> while (i < s.length && s[i] != '\n') i++
                c == '/' && s.getOrNull(i + 1) == '*' -> i = s.indexOf("*/", i + 2).let { if (it < 0) s.length else it + 2 }
                c == '，' -> { out.append(','); i++ }
                c == '：' -> { out.append(':'); i++ }
                loose && c.isLetter() -> word()
                else -> { out.append(c); i++ }
            }
        }
        return false
    }

    /** A quote ends a string when something follows that can only come after one. */
    private fun ends(at: Int): Boolean = next(at + 1).let { it == null || it in ",:}]，：" } || (loose && Regex("\\A\\s*[$DOUBLE$SINGLE]?[A-Za-z_]+[$DOUBLE$SINGLE]?\\s*:").containsMatchIn(s.substring(at + 1, minOf(s.length, at + 40))))

    private fun string(quote: Char): Boolean {
        // Inside straight quotes a curly one is just a character. Curly ones are often mixed, so any of them can end what a curly one began.
        val closers = if (quote == '"') "\"" else if (quote in SINGLE) SINGLE else DOUBLE
        out.append('"'); i++
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' -> {
                    val n = s.getOrNull(i + 1) ?: return false
                    if (n in "\"\\/bfnrt" || (n == 'u' && Regex("[0-9a-fA-F]{4}").matches(s.substring(minOf(s.length, i + 2), minOf(s.length, i + 6))))) out.append(c).append(n)
                    // Markdown writes \_ and \*, which JSON doesn't know
                    else out.append(n)
                    i += 2
                }
                c in closers && ends(i) -> { out.append('"'); i++; return true }
                c == '"' -> { out.append("\\\""); i++ }
                c == '\n' || c == '\r' || c == '\t' -> { out.append(' '); i++ }
                else -> { out.append(c); i++ }
            }
        }
        return false
    }

    /** A name without quotes, or true, false and nothing in another language's spelling. */
    private fun word() {
        val w = Regex("[\\p{L}_][\\p{L}\\p{N}_]*").find(s, i)!!.value
        i += w.length
        separate()
        if (next(i) in listOf(':', '：')) out.append('"').append(w).append('"')
        else out.append(when (w.lowercase()) { "true" -> "true"; "false" -> "false"; "none", "null", "nan", "undefined" -> "null"; else -> "\"$w\"" })
    }

    /** What was finished before the text stopped, closed properly and marked as cut off. Null when nothing was. */
    fun saved(): String? = cut?.let { c ->
        val text = StringBuilder(out.substring(0, c.at)).append(']')
        c.open.dropLast(1).reversed().forEachIndexed { k, b -> text.append(if (b == '{') (if (k == 0) ",\"cutOff\":true}" else "}") else "]") }
        text.toString()
    }
}

/** Where JSON can begin: a bracket with a quoted name or another object in it. Brackets in a sentence, such as {this}, don't count. */
private fun begins(s: String, i: Int, loose: Boolean): Boolean {
    if (s[i] != '{' && s[i] != '[') return false
    val n = s.drop(i + 1).firstOrNull { !it.isWhitespace() }
    return if (s[i] == '{') n != null && (n in DOUBLE || n in SINGLE || n == '}' || (loose && n.isLetter())) else n == '{' || n == ']'
}

private fun blocksIn(s: String, loose: Boolean): Blocks {
    val whole = mutableListOf<String>()
    var i = 0
    while (i < s.length) {
        if (!begins(s, i, loose)) { i++; continue }
        val copy = JsonCopy(s, i, loose)
        if (copy.run()) { whole += copy.text; i = copy.end } else return Blocks(whole, true, copy.saved())
    }
    return Blocks(whole, false, null)
}

/** The outermost JSON object in an answer, as strict JSON. When there are several, the last one that can be read. */
fun jsonIn(text: String): String = blocksIn(visibleText(text), false).let { b ->
    b.whole.lastOrNull { it.startsWith("{") && runCatching { JSONObject(it) }.isSuccess } ?: throw MealProblem(if (b.stopped) STOPPED else if (b.whole.isEmpty()) NONE else MISTAKE) }

private const val STOPPED = "It stops partway, so the end is missing. Copy the whole answer."
private const val NONE = "There's no JSON in it. It should start with { and end with }."
private const val MISTAKE = "The JSON has a mistake in it, such as a missing comma or quote."
/** Only the empty form in the prompt has this. */
private const val FORM = "meat|veg|sauce|other"

/** One meal or several, whether the AI wrapped them in an object, a list, or one more object around that. */
private fun mealRoot(block: String): JSONObject? = runCatching {
    if (block.startsWith("[")) {
        val list = JSONArray(block)
        val first = list.optJSONObject(0)
        if (first == null || !first.has("items")) JSONObject().put("items", list) else if (list.length() == 1 && !first.has("id")) first else JSONObject().put("meals", list)
    } else JSONObject(block).let { o -> if (isMeal(o)) o else o.keys().asSequence().toList().singleOrNull()?.let { o.optJSONObject(it) }?.takeIf { isMeal(it) } ?: o }
}.getOrNull()
private fun isMeal(o: JSONObject) = o.has("items") || o.has("meals")

/** The meal, or meals, in an answer. The last one counts, because that's the AI's final word if it corrected itself. */
fun mealObject(text: String): JSONObject {
    val s = visibleText(text)
    if (s.isBlank()) throw MealProblem("There's nothing here yet.")
    val found = blocksIn(s, false)
    val (form, answers) = found.whole.partition { FORM in it }
    val roots = answers.mapNotNull { mealRoot(it) }
    roots.lastOrNull { isMeal(it) }?.let { return it }
    throw MealProblem(when {
        found.stopped -> STOPPED
        roots.isNotEmpty() -> "It has no \"items\" list."
        answers.isNotEmpty() -> MISTAKE
        form.isNotEmpty() -> "That's the prompt itself. Send it to your AI app with the photo, then copy the answer."
        else -> NONE
    })
}

/**
 * What "Sanitize & Retry" puts in the box: the same answer as clean JSON, after repairs the first try doesn't dare. An answer that stops partway
 * keeps only the foods that are complete and is marked, so the review says so.
 */
fun sanitizeMeal(text: String): String {
    val found = blocksIn(visibleText(text), true)
    val meal = found.whole.filter { FORM !in it }.mapNotNull { mealRoot(it) }.lastOrNull { isMeal(it) }
        ?: found.saved?.let { mealRoot(it) }?.takeIf { isMeal(it) }?.put("cutOff", true)
        ?: throw MealProblem("There's nothing in it that can be repaired. Copy the answer again, or use Copy Repair Prompt.")
    return meal.toString(2)
}

// ---- Looking at what was pasted ----

/** "1,204 characters, 2 of them invisible, 18 curly quotes" */
fun rawFacts(text: String): String {
    val hidden = invisible.findAll(text).sumOf { it.value.length } + oddSpaces.findAll(text).count()
    val curly = text.count { it in "“”„‟‘’" }
    return listOfNotNull("%,d characters".format(text.length), if (hidden > 0) "$hidden of them invisible" else null, if (curly > 0) "$curly curly quotes" else null, if ("```" in text) "Markdown fences" else null).joinToString(", ")
}

/** The start and the end on a few lines. */
fun rawPreview(text: String, most: Int = 170): String = text.replace(Regex("\\s+"), " ").trim().let { if (it.length <= most) it else it.take(most * 2 / 3) + " … " + it.takeLast(most / 3) }

/** The text with everything that can't be seen written out, such as ⟨U+200B⟩. */
fun rawMarked(text: String): String = text.take(6000).replace(Regex("${invisible.pattern}|${oddSpaces.pattern}")) { "⟨U+%04X⟩".format(it.value[0].code) } + if (text.length > 6000) "\n…" else ""
