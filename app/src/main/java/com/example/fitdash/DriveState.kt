package com.example.fitdash

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.json.JSONObject

/*
 * The rules of the optional Google Drive backup, apart from Google and Android, so every one of them can be tested. There's no FitDash server: a phone writes one
 * compressed file into a hidden folder of your own Drive, and another phone reads it. Nothing is ever replaced without asking once both sides have something.
 */

const val SNAPSHOT_FILE = "fitdash_state.json.gz"
/** The form of the envelope around a backup. */
private const val SNAPSHOT_FORM = 1

/** What's in a set of data, in a few numbers, to tell two of them apart. `updatedAt` is when it was last changed, and `schema` the version of its database. */
data class DataInfo(val updatedAt: Long, val schema: Int, val device: String, val sets: Int, val foods: Int, val weighIns: Int, val lastDay: String?) {
    val empty get() = sets == 0 && foods == 0 && weighIns == 0
    fun json(): JSONObject = JSONObject().put("updatedAt", updatedAt).put("schema", schema).put("device", device).put("sets", sets).put("foods", foods).put("weighIns", weighIns).put("lastDay", lastDay ?: JSONObject.NULL)
    companion object { fun read(o: JSONObject): DataInfo? = if (!o.has("updatedAt")) null else DataInfo(o.optLong("updatedAt"), o.optInt("schema"), o.optString("device").take(60), o.optInt("sets"), o.optInt("foods"), o.optInt("weighIns"), if (o.isNull("lastDay")) null else o.optString("lastDay")) }
}

class Snapshot(val info: DataInfo, val backup: String)

/** The file that goes to Drive: what's in it first, then the same backup a file on the phone would have, all of it compressed. */
fun packSnapshot(info: DataInfo, backup: String, app: String): ByteArray {
    val text = JSONObject().put("app", "FitDash").put("snapshot", SNAPSHOT_FORM).put("version", app).put("info", info.json()).put("backup", JSONObject(backup)).toString()
    return ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()
}

/** Throws a SourceTrouble when it isn't one of FitDash's, or is damaged. */
fun openSnapshot(bytes: ByteArray): Snapshot {
    val o = try { JSONObject(GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes().decodeToString() }) } catch (e: Exception) { throw SourceTrouble("The backup in Google Drive is damaged and can't be read.") }
    val info = o.optJSONObject("info")?.let { DataInfo.read(it) }
    val backup = o.optJSONObject("backup")
    if (o.optString("app") != "FitDash" || info == null || backup == null) throw SourceTrouble("The file in Google Drive isn't a FitDash backup.")
    if (o.optInt("snapshot") > SNAPSHOT_FORM) throw SourceTrouble("A later version of FitDash made this backup. Update FitDash first.")
    return Snapshot(info, backup.toString())
}

/** The same data gives the same mark, so nothing is sent twice. */
fun dataMark(backup: String): String = MessageDigest.getInstance("SHA-256").digest(backup.toByteArray()).joinToString("") { "%02x".format(it) }

/** What to do when a phone and Drive meet. */
enum class DriveStep {
    /** Both sides are the same, or there's nothing anywhere. */
    NOTHING,
    /** Drive has nothing, or only what this phone put there before. */
    UPLOAD,
    /** This phone is empty and Drive isn't, so one tap brings everything back. */
    OFFER_RESTORE,
    /** Both have something of their own. Only you can say which one counts. */
    ASK,
    /** A later FitDash made it. This one can't read it and mustn't replace it. */
    UPDATE_FIRST
}

/** `seen` is the `updatedAt` of the backup this phone last wrote or restored, and `dirty` whether something changed here since. */
fun driveStep(here: DataInfo, there: DataInfo?, seen: Long?, dirty: Boolean): DriveStep = when {
    there == null -> if (here.empty) DriveStep.NOTHING else DriveStep.UPLOAD
    there.schema > here.schema -> DriveStep.UPDATE_FIRST
    here.empty -> if (there.empty) DriveStep.NOTHING else DriveStep.OFFER_RESTORE
    // The backup is the one this phone made, so its own newer data can go on top
    seen == there.updatedAt -> if (dirty) DriveStep.UPLOAD else DriveStep.NOTHING
    there.empty -> DriveStep.UPLOAD
    else -> DriveStep.ASK
}

/** Which side was changed last, for the hint next to the choice. Null when they're too close to say. */
fun newerSide(here: DataInfo, there: DataInfo): Boolean? = (there.updatedAt - here.updatedAt).let { if (kotlin.math.abs(it) < 60_000) null else it > 0 }

/** The one to use: what was typed in the app, or else what this build came with. Null means the button stays off. */
fun clientIdFrom(typed: String?, built: String?): String? = listOf(typed, built).firstOrNull { it != null && validClientId(it) }?.trim()

/** "Just now", "2m ago", "3h ago", "5d ago" */
fun syncedAgo(at: Long, now: Long): String = ((now - at) / 60_000).let { m -> when { m < 1 -> "just now"; m < 60 -> "${m}m ago"; m < 48 * 60 -> "${m / 60}h ago"; else -> "${m / 1440}d ago" } }
