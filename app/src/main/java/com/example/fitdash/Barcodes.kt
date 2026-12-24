package com.example.fitdash

import java.util.concurrent.atomic.AtomicBoolean

/** The barcodes on packaged food. */
enum class CodeKind { EAN_8, EAN_13, UPC_A, UPC_E }

/** The last digit follows from the others, which catches nearly every misread and typo. The same rule covers EAN-8, UPC-A, EAN-13 and GTIN-14. */
fun checkDigitFits(code: String): Boolean = code.length in setOf(8, 12, 13, 14) && code.all { it.isDigit() } &&
    (code.dropLast(1).reversed().mapIndexed { i, c -> (c - '0') * if (i % 2 == 0) 3 else 1 }.sum() + (code.last() - '0')) % 10 == 0

/** The full UPC-A number behind a short UPC-E one: number system, six digits, check digit. Databases only know the long form. Null if it isn't one. */
fun expandUpcE(code: String): String? {
    if (code.length != 8 || code[0] !in "01" || !code.all { it.isDigit() }) return null
    val d = code.substring(1, 7)
    val body = when (d[5]) {
        '0', '1', '2' -> d.substring(0, 2) + d[5] + "0000" + d.substring(2, 5)
        '3' -> d.substring(0, 3) + "00000" + d.substring(3, 5)
        '4' -> d.substring(0, 4) + "00000" + d[4]
        else -> d.substring(0, 5) + "0000" + d[5]
    }
    return "${code[0]}$body${code[7]}".takeIf { checkDigitFits(it) }
}

/** The number to look up for a code the camera read, or null if it was misread. */
fun productCode(raw: String, kind: CodeKind): String? = raw.filter { it.isDigit() }.let { d ->
    if (kind == CodeKind.UPC_E && d.length == 8) expandUpcE(d) else d.takeIf { checkDigitFits(it) } }

/** What a typed number can stand for, likeliest first. Eight digits can be an EAN-8 or a UPC-E. Empty when a digit must be wrong. */
fun typedCodes(text: String): List<String> = text.filter { it.isDigit() }.let { d ->
    listOfNotNull(d.takeIf { checkDigitFits(it) }, expandUpcE(d),
        // Under a UPC-E the middle six digits are printed largest, so sometimes only those get typed
        if (d.length == 6) (0..9).firstNotNullOfOrNull { expandUpcE("0$d$it") } else null).distinct()
}

/**
 * Every way a database may have written the same number. A UPC-A code is an EAN-13 with a zero in front, and shipping codes have two, so what's 12 digits on the
 * package can be stored with 11 to 14. A search that takes the digits as a word only finds the one it's asked for.
 */
fun codeForms(code: String): List<String> {
    val digits = code.filter { it.isDigit() }
    val key = barcodeKey(digits) ?: return emptyList()
    return (listOf(digits) + listOf(8, 12, 13, 14).filter { it >= key.length }.map { key.padStart(it, '0') } + key).distinct()
}

/** The number the way Open Food Facts files it: 13 digits, or 8 for the short codes. */
fun paddedCode(code: String): String = code.filter { it.isDigit() }.let { d -> (barcodeKey(d) ?: d).let { it.padStart(if (it.length <= 8) 8 else 13, '0') } }

/** Lets one code through and then nothing until it's released. A code has to be read twice in a row, and the same one isn't taken again right after. */
class ScanLock(private val cooldownMs: Long = 1500, private val now: () -> Long = System::currentTimeMillis) {
    private var last: String? = null
    private var taken: String? = null
    private var releasedAt = Long.MIN_VALUE / 2
    @Volatile var locked = false
        private set
    @Synchronized fun offer(code: String): Boolean {
        if (locked || (code == taken && now() - releasedAt < cooldownMs)) return false
        if (code != last) { last = code; return false }
        last = null; taken = code; locked = true
        return true
    }
    @Synchronized fun release() { if (locked) { locked = false; releasedAt = now(); last = null } }
}

/**
 * Passes camera frames to the reader and gives each one back exactly once, whether reading works, finds nothing, fails or can't even start.
 * CameraX sends no new frame while one is still held, so a single one that isn't given back would freeze the scanner.
 */
class FrameGate<F>(private val lock: ScanLock, private val read: (frame: F, codes: (List<String>) -> Unit, done: () -> Unit) -> Unit, private val close: (F) -> Unit, private val found: (String) -> Unit) {
    fun frame(f: F) {
        val closed = AtomicBoolean()
        val done = { if (closed.compareAndSet(false, true)) close(f) }
        if (lock.locked) { done(); return }
        try { read(f, { codes -> codes.firstOrNull { lock.offer(it) }?.let(found) }, done) } catch (e: Exception) { done() }
    }
}

enum class CameraAccess { GRANTED, ASK, DENIED, BLOCKED }

/** Android doesn't say "never ask again" outright: it's when it was asked before and no longer wants a reason shown. */
fun cameraAccess(granted: Boolean, asked: Boolean, wantsReason: Boolean): CameraAccess =
    if (granted) CameraAccess.GRANTED else if (wantsReason) CameraAccess.DENIED else if (asked) CameraAccess.BLOCKED else CameraAccess.ASK

/** What to say when no database could be asked. */
fun lookupTrouble(state: SourceState): String = when (state) {
    SourceState.RateLimited -> "Too many lookups in a minute. Wait a little, then try again."
    SourceState.Off -> "Every food source that knows barcodes is off. Turn one on in Settings under Food Databases."
    SourceState.Slow -> "The food database is taking too long. Try again."
    else -> "Couldn't reach the food databases. Check your connection. Products you've logged before still scan offline."
}
