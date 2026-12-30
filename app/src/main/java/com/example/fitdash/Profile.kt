package com.example.fitdash

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.HealthConnectClient
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun prefs(c: Context): SharedPreferences = Lenient(c.getSharedPreferences("settings", Context.MODE_PRIVATE))

/** Android closes the app when a setting was saved as another kind of value than it's read as, which a backup from another version can cause. This reads it as well as it can. */
class Lenient(private val p: SharedPreferences) : SharedPreferences by p {
    override fun equals(other: Any?) = other is Lenient && other.p === p
    override fun hashCode() = p.hashCode()
    private inline fun <T> safe(key: String?, ifNot: T, read: () -> T, other: (Any) -> T?): T = try { read() } catch (e: ClassCastException) { p.all[key]?.let(other) ?: ifNot }
    override fun getInt(key: String?, ifNot: Int) = safe(key, ifNot, { p.getInt(key, ifNot) }) { "$it".toDoubleOrNull()?.toInt() }
    override fun getLong(key: String?, ifNot: Long) = safe(key, ifNot, { p.getLong(key, ifNot) }) { "$it".toLongOrNull() ?: "$it".toDoubleOrNull()?.toLong() }
    override fun getFloat(key: String?, ifNot: Float) = safe(key, ifNot, { p.getFloat(key, ifNot) }) { "$it".toFloatOrNull() }
    override fun getBoolean(key: String?, ifNot: Boolean) = safe(key, ifNot, { p.getBoolean(key, ifNot) }) { "$it".toBooleanStrictOrNull() }
    override fun getString(key: String?, ifNot: String?) = safe(key, ifNot, { p.getString(key, ifNot) }) { if (it is Set<*>) null else "$it" }
    override fun getStringSet(key: String?, ifNot: Set<String>?) = safe(key, ifNot, { p.getStringSet(key, ifNot) }) { null }
}

/** What you've typed in, or nothing. There's no built-in name, so a copy shared with a friend never shows someone else's. */
fun displayName(c: Context): String = cleanName(prefs(c).getString("name", null))
fun saveDisplayName(c: Context, typed: String) = prefs(c).edit().apply { if (typed.isBlank()) remove("name") else putString("name", typed) }.apply()

fun cleanName(saved: String?): String = saved?.trim().orEmpty().take(40)

/** The dashboard's headline: your name, or the time of day when there isn't one. */
fun headline(name: String, hour: Int): String = cleanName(name).ifEmpty { if (hour in 5..11) "Good morning" else if (hour in 12..16) "Good afternoon" else "Good evening" }

/** The profile photo is copied into app storage as a 512 px square, so it keeps working if the original is deleted. */
object Photo {
    var version by mutableIntStateOf(0)
        private set
    fun file(c: Context) = File(c.filesDir, "avatar.jpg")

    suspend fun save(c: Context, uri: Uri) = withContext(Dispatchers.IO) {
        val resolver = c.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 512) sample *= 2
        val image = resolver.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("not a picture")
        val turn = resolver.openInputStream(uri)!!.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }
        val side = minOf(image.width, image.height)
        val fit = Matrix().apply { postRotate(turn); postScale(512f / side, 512f / side) }
        val square = Bitmap.createBitmap(image, (image.width - side) / 2, (image.height - side) / 2, side, side, fit, true)
        file(c).outputStream().use { square.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        withContext(Dispatchers.Main) { version++ }
    }

    fun remove(c: Context) { file(c).delete(); version++ }
}

@Composable
fun Avatar(name: String, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val image = remember(Photo.version) { Photo.file(context).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }?.asImageBitmap() }
    Box(modifier.size(size).clip(CircleShape).background(Color(0xFFE8E4DC)).border(androidx.compose.ui.unit.Dp(1f), Line, CircleShape), contentAlignment = Alignment.Center) {
        if (image != null) Image(image, "Profile photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else if (name.isBlank()) Icon24(Ico.Person, null, Night.bg, size * 0.56f)
        else Text(name.trim().take(1).uppercase(), color = Night.bg, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Bold)
    }
}

const val MYFITNESSPAL = "com.myfitnesspal.android"
/** Fitbit became Google Health in 2026 and kept its package name. */
const val GOOGLE_HEALTH = "com.fitbit.FitbitMobile"

/** Opens the app, or its Play Store page if it isn't installed, or that page in a browser if there is no Play Store. */
fun openApp(c: Context, id: String) {
    val launch = c.packageManager.getLaunchIntentForPackage(id)
    val tries = listOfNotNull(launch, Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$id")),
        Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$id")))
    for (intent in tries) try {
        c.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return
    } catch (e: RuntimeException) { /* try the next one */ }
    toast(c, "Couldn't open that app")
}

/** Opens a web page. A phone without a browser gets to see the address. */
fun openLink(c: Context, url: String) {
    try { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (e: RuntimeException) { toast(c, "No browser found. The address is ${url.removePrefix("https://")}") }
}

fun openHealthConnect(c: Context) = try {
    c.startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
} catch (e: RuntimeException) { openApp(c, "com.google.android.apps.healthdata") }
