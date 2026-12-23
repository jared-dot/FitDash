package com.example.fitdash

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

enum class MassUnit(val label: String) { LBS("lbs"), PERCENT("%") }

/** The three parts a DEXA report splits body weight into. */
enum class Part(val label: String) { FAT("Fat"), LEAN("Lean soft tissue"), BONE("Bone") }

fun percentOfTotal(lbs: Double, totalLbs: Double): Double = lbs / totalLbs * 100

/** To a tenth of a pound, like the report. */
fun lbsOfTotal(percent: Double, totalLbs: Double): Double = Math.round(totalLbs * percent / 10) / 10.0

/** A number as it was typed. */
data class MassInput(val value: Double, val unit: MassUnit) {
    fun lbs(totalLbs: Double) = if (unit == MassUnit.LBS) value else lbsOfTotal(value, totalLbs)
    /** The same amount in the other unit, such as "105.4 lbs = 69.1%". */
    fun both(totalLbs: Double) = if (unit == MassUnit.LBS) "${fmt(value)} lbs = %.1f%%".format(percentOfTotal(value, totalLbs)) else "${fmt(value)}%% = %.1f lbs".format(lbs(totalLbs))
}

/** Numbers that would add up if they were percentages, and the question to ask about them. */
data class DidYouMean(val parts: Set<Part>, val text: String, val yes: String)

sealed interface ScanCheck {
    data class Fine(val lbs: Map<Part, Double>) : ScanCheck
    data class Wrong(val message: String, val hint: DidYouMean? = null) : ScanCheck
}

const val SCAN_TOLERANCE_LBS = 1.0

private fun addsUp(sumLbs: Double, totalLbs: Double) = abs(sumLbs - totalLbs) <= SCAN_TOLERANCE_LBS + 1e-6

/** Pounds typed where the report's percentage was copied. Tries the fewest changes first. */
private fun didYouMean(totalLbs: Double, input: Map<Part, MassInput>): DidYouMean? {
    val typedLbs = input.filter { it.value.unit == MassUnit.LBS && it.value.value <= 100 }.keys.toList()
    val options = (1 until (1 shl typedLbs.size)).map { bits -> typedLbs.filterIndexed { i, _ -> bits shr i and 1 == 1 }.toSet() }
    fun lbs(part: Part, asPercent: Set<Part>) = input.getValue(part).let { if (part in asPercent) lbsOfTotal(it.value, totalLbs) else it.lbs(totalLbs) }
    fun sum(asPercent: Set<Part>) = input.keys.sumOf { lbs(it, asPercent) }
    val best = options.filter { addsUp(sum(it), totalLbs) }.minWithOrNull(compareBy({ it.size }, { abs(sum(it) - totalLbs) })) ?: return null
    val parts = Part.entries.filter { it in best }
    fun list(texts: List<String>) = if (texts.size < 2) texts.joinToString() else texts.dropLast(1).joinToString(", ") + " and " + texts.last()
    val percent = list(parts.map { "${fmt(input.getValue(it).value)}%" })
    return DidYouMean(best, "Did you mean $percent? That's ${list(parts.map { "%.1f".format(lbs(it, best)) })} lbs.", "Yes, use $percent")
}

/** Whether a scan can be saved: everything filled in, and lean + fat + bone within a pound of the total. */
fun checkScan(totalLbs: Double?, input: Map<Part, MassInput>): ScanCheck {
    if (totalLbs == null) return ScanCheck.Wrong("Enter the total weight from your report, in lbs.")
    if (totalLbs !in 50.0..900.0) return ScanCheck.Wrong("Total weight should be between 50 and 900 lbs.")
    val missing = Part.entries.filter { it !in input }
    if (missing.isNotEmpty()) return ScanCheck.Wrong("Enter ${missing.joinToString(" and ") { it.label.lowercase() }}." + if (Part.BONE in missing) " Bone is on your report too, often as BMC." else "")
    input.entries.firstOrNull { it.value.value <= 0 }?.let { return ScanCheck.Wrong("${it.key.label} has to be more than 0.") }
    val lbs = input.mapValues { it.value.lbs(totalLbs) }
    val sum = lbs.values.sum()
    if (!addsUp(sum, totalLbs)) return ScanCheck.Wrong("Lean, fat and bone add up to %.1f lbs, but the total is ${fmt(totalLbs)} lbs. They have to be within 1 lb.".format(sum), didYouMean(totalLbs, input))
    val fat = percentOfTotal(lbs.getValue(Part.FAT), totalLbs)
    if (fat !in 2.0..75.0) return ScanCheck.Wrong("That's %.1f%% body fat. Check that fat and lean aren't swapped.".format(fat))
    return ScanCheck.Fine(lbs)
}

// ---- What a saved scan says. Percentages and fat-free mass are always worked out from the pounds. ----

private fun BodyScan.share(lbs: Double?) = if (lbs == null || totalWeightLbs == null) null else percentOfTotal(lbs, totalWeightLbs)
val BodyScan.fatPercent: Double? get() = share(fatLbs) ?: oldFatPercent
val BodyScan.leanSoftTissuePercent: Double? get() = share(leanSoftTissueLbs)
val BodyScan.bonePercent: Double? get() = share(boneLbs)

/** What's wrong with a scan saved before the parts had to add up. Null when it's fine, or when only bone is missing. */
fun scanProblem(s: BodyScan): String? {
    val total = s.totalWeightLbs ?: return null
    val lean = s.leanSoftTissueLbs ?: return null
    val fat = s.fatLbs ?: return null
    if (s.boneLbs != null) return if (addsUp(lean + fat + s.boneLbs, total)) null else "Lean, fat and bone don't add up to the total."
    // Bone is usually 2 to 5% of body weight, so a tenth is already far too much to leave for it
    val left = total - lean - fat
    if (left in -SCAN_TOLERANCE_LBS..total * 0.1) return null
    val meant = lbsOfTotal(lean, total)
    return if (left > 0 && total - meant - fat in 0.0..total * 0.1) "Lean soft tissue looks like a percentage: ${fmt(lean)}%% would be %.1f lbs.".format(meant) else "Lean soft tissue and fat don't fit the total weight."
}

/** Lean soft tissue plus bone. While bone is missing or the parts don't add up, it's the total minus fat, which is the same thing on a report. */
val BodyScan.fatFreeMassLbs: Double? get() =
    if (leanSoftTissueLbs != null && boneLbs != null && scanProblem(this) == null) leanSoftTissueLbs + boneLbs
    else if (totalWeightLbs != null && fatLbs != null) totalWeightLbs - fatLbs else null

/** "105.4 lbs (69.1%)" */
fun massText(lbs: Double, percent: Double?): String = "%.1f lbs".format(lbs) + (percent?.let { " (%.1f%%)".format(it) } ?: "")

/** Every number of a scan with its unit, for the coach. */
fun scanExport(s: BodyScan): String = listOf(
    "total weight " + (s.totalWeightLbs?.let { "%.1f lbs (calculated by the scanner, not weighed)".format(it) } ?: "not given"),
    "lean soft tissue " + (if (scanProblem(s) != null) "not usable, the saved numbers don't add up" else s.leanSoftTissueLbs?.let { massText(it, s.leanSoftTissuePercent) } ?: "not given"),
    "fat " + (s.fatLbs?.let { massText(it, s.fatPercent) } ?: s.fatPercent?.let { "%.1f%%".format(it) } ?: "not given"),
    "bone " + (s.boneLbs?.let { massText(it, s.bonePercent) } ?: "not given"),
    "fat-free mass " + (s.fatFreeMassLbs?.let { "%.1f lbs".format(it) } ?: "not given")).joinToString(", ")

/** What you'd weigh at a body fat, if fat-free mass stays the same. */
fun weightAtBodyFat(fatFreeMassLbs: Double, bodyFatPercent: Double): Double = fatFreeMassLbs / (1 - bodyFatPercent / 100)

/** Points out a goal weight that's more than 3 lbs from where the goal body fat would land. Null when they agree or something isn't set. */
fun goalCheck(goalWeightLbs: Double?, goalBodyFat: Double?, fatFreeMassLbs: Double?): String? {
    if (goalWeightLbs == null || fatFreeMassLbs == null || goalBodyFat == null || goalBodyFat !in 1.0..60.0) return null
    val weight = weightAtBodyFat(fatFreeMassLbs, goalBodyFat)
    return if (abs(goalWeightLbs - weight) <= 3) null else "${fmt(goalBodyFat)}% is about ${weight.roundToInt()} lbs at your current fat-free mass."
}

/** Your weight for strength ratios and calorie math: the scale's, or the last scan's if you've never weighed in. */
fun bodyweight(entries: List<BodyEntry>, scans: List<BodyScan>): Double? =
    entries.lastOrNull { it.weight != null }?.weight ?: scans.filter { it.totalWeightLbs != null }.maxByOrNull { it.date }?.totalWeightLbs

// ---- Scans from the main build and older backups: weight, body fat % and one lean number ----

/**
 * Moves every scan to pounds. Fat keeps its exact percentage, lean stays the number that was typed, and bone starts blank because
 * nothing recorded it. A scan without a weight can't be turned into pounds, so its percentage is kept as it was.
 */
val scansToPounds = listOf(
    "CREATE TABLE IF NOT EXISTS `BodyScan_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL, `totalWeightLbs` REAL, `leanSoftTissueLbs` REAL, `fatLbs` REAL, `boneLbs` REAL, `notes` TEXT NOT NULL, `oldFatPercent` REAL)",
    "INSERT INTO `BodyScan_new` (`id`, `date`, `totalWeightLbs`, `leanSoftTissueLbs`, `fatLbs`, `boneLbs`, `notes`, `oldFatPercent`) " +
        "SELECT `id`, `date`, `weight`, `lean`, `weight` * `fat` / 100.0, NULL, `notes`, CASE WHEN `weight` IS NULL THEN `fat` END FROM `BodyScan`",
    "DROP TABLE `BodyScan`",
    "ALTER TABLE `BodyScan_new` RENAME TO `BodyScan`")

/**
 * Version 0.6.4 already kept scans in pounds, and the main build set those aside untouched. Each is put back with its bone and exact fat, unless
 * the scan was changed or deleted in between.
 */
val scansPickedUp = listOf(
    "INSERT OR REPLACE INTO `BodyScan` (`id`, `date`, `totalWeightLbs`, `leanSoftTissueLbs`, `fatLbs`, `boneLbs`, `notes`, `oldFatPercent`) " +
        "SELECT p.`id`, p.`date`, p.`totalWeightLbs`, p.`leanSoftTissueLbs`, p.`fatLbs`, p.`boneLbs`, b.`notes`, p.`oldFatPercent` FROM `BodyScanInPounds` p JOIN `BodyScan` b ON b.`id` = p.`id` " +
        "WHERE b.`date` = p.`date` AND b.`totalWeightLbs` IS p.`totalWeightLbs` AND b.`leanSoftTissueLbs` IS p.`leanSoftTissueLbs`",
    "DROP TABLE `BodyScanInPounds`")

/** The same for one row of an older backup. Rows from this version pass through unchanged. */
fun scanRowToPounds(row: JSONObject): JSONObject {
    if (!row.has("fat")) return row
    val weight = if (row.has("weight")) row.getDouble("weight") else null
    val fat = row.getDouble("fat")
    return JSONObject().put("id", row.get("id")).put("date", row.getString("date")).put("notes", row.optString("notes")).apply {
        if (weight == null) put("oldFatPercent", fat) else { put("totalWeightLbs", weight); put("fatLbs", weight * fat / 100.0) }
        if (row.has("lean")) put("leanSoftTissueLbs", row.getDouble("lean"))
    }
}
