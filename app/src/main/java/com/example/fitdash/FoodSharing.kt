package com.example.fitdash

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.sp
import java.net.URLEncoder
import java.util.Locale
import kotlinx.coroutines.launch
import org.json.JSONObject

/*
 * Giving a food back to Open Food Facts, the free database that anyone can add to. It's optional and takes your own account there, because every change on their site
 * carries a name. Others will rely on the numbers, so only what you compared with the package can go: never an AI's estimate, and never another database's entry.
 */

/** Whether a barcode's last digit fits the others, which a slip in typing or scanning breaks. */
fun validBarcode(code: String?): Boolean {
    val d = code?.trim().orEmpty()
    if (d.length !in setOf(8, 12, 13, 14) || !d.all { it.isDigit() }) return false
    val sum = d.dropLast(1).reversed().mapIndexed { i, c -> (c - '0') * if (i % 2 == 0) 3 else 1 }.sum()
    return (10 - sum % 10) % 10 == d.last() - '0'
}

/** Why a food can't be shared, or null when it can. Whether it was compared with the package is asked last, because it's the one thing that can be done right there. */
fun shareProblem(f: FoodItem): String? = when {
    f.source == FoodSource.OFF -> "It came from Open Food Facts, so they have it already."
    f.source in setOf(FoodSource.USDA, FoodSource.FATSECRET) -> "Its numbers came from ${f.source.label}. Only what you read off a package yourself can be shared. Scan its label to make a food of your own."
    f.source == FoodSource.RECIPE || f.source == FoodSource.HEALTH -> "Only packaged foods can be shared."
    f.barcode.isNullOrBlank() -> "Open Food Facts is sorted by barcode, and this food has none. It stays in your foods. You can add the package's barcode under Edit Food."
    !validBarcode(f.barcode) -> "Its barcode has a mistake in it. Correct it under Edit Food."
    f.name.isBlank() || !f.complete -> "It needs a name, calories, protein, carbs and fat."
    else -> null
}

/** What's sent, in Open Food Facts' own names. The numbers go the way the label has them: for one serving where its size is known, and otherwise for 100 g. */
fun shareFields(f: FoodItem): Map<String, String> {
    val serving = f.perServing || f.servingGrams != null
    val x = if (f.perServing) 1.0 else (f.servingGrams ?: 100.0) / 100
    fun n(v: Double) = fmt(Math.round(v * x * 1000) / 1000.0)
    val out = linkedMapOf("code" to f.barcode.orEmpty().trim(), "product_name" to f.name.trim())
    if (f.brand.isNotBlank()) out["brands"] = f.brand.trim()
    out["nutrition_data_per"] = if (serving) "serving" else "100g"
    if (serving) out["serving_size"] = f.servingGrams?.let { g -> "${fmt(tenth(g))} ${if (f.ml) "ml" else "g"}".let { if (f.servingText.isBlank() || f.servingText.any { c -> c == '(' }) it else "${f.servingText} ($it)" } } ?: f.servingText.ifBlank { "1 serving" }
    fun put(name: String, value: Double?, unit: String) { if (value != null) { out["nutriment_$name"] = n(value); out["nutriment_${name}_unit"] = unit } }
    put("energy-kcal", f.kcal, "kcal"); put("fat", f.fat, "g"); put("carbohydrates", f.carbs, "g"); put("proteins", f.protein, "g")
    readNutrition(f.nutrients).forEach { (k, v) -> put(k.off, v, if (k.unit == "mcg") "µg" else k.unit) }
    f.ingredients?.takeIf { it.isNotBlank() }?.let { out["ingredients_text"] = it.trim() }
    out["comment"] = "Read off the package and checked by the user in FitDash"
    return out
}

object OpenFoodFactsAccount {
    private const val SITE = "https://world.openfoodfacts.org"
    private const val USER = "off_user"
    private const val PASSWORD = "off_password"
    private val headers get() = mapOf("User-Agent" to "FitDash - Android - Version ${BuildConfig.VERSION_NAME} (https://github.com/jared-dot/FitDash)", "Accept" to "application/json")
    private fun form(fields: Map<String, String>) = fields.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }

    fun user(c: Context) = SecretBox.get(c, USER)
    fun ready(c: Context) = user(c).isNotEmpty() && SecretBox.get(c, PASSWORD).isNotEmpty()
    fun signOut(c: Context) { SecretBox.put(c, USER, ""); SecretBox.put(c, PASSWORD, "") }

    /** Checks the name and password with Open Food Facts, and keeps them encrypted on this phone only when they're right. Null when that worked, or else what's wrong. */
    suspend fun signIn(c: Context, user: String, password: String): String? {
        if ('@' in user) return "Use your user name there, not your email address."
        val a = try { http("$SITE/cgi/session.pl", headers, form = form(mapOf("user_id" to user.trim(), "password" to password, "body" to "1"))) } catch (e: SourceProblem) { return "Open Food Facts couldn't be reached. Check your connection." }
        val status = runCatching { JSONObject(a.text).optInt("status", -1) }.getOrNull()
        if (a.code in listOf(401, 403) || status == 0) return "Open Food Facts doesn't know this user name and password."
        if (a.code != 200) return "Open Food Facts answered with error ${a.code}. Try again later."
        return if (SecretBox.put(c, USER, user.trim()) && SecretBox.put(c, PASSWORD, password)) null else { signOut(c); "This phone couldn't store the password safely, so it wasn't kept." }
    }

    /** Null when it was saved there. */
    suspend fun send(c: Context, f: FoodItem): String? {
        shareProblem(f)?.let { return it }
        if (!f.checked) return "Compare its numbers with the package first."
        val fields = shareFields(f) + mapOf("lc" to Locale.getDefault().language, "app_name" to "FitDash", "app_version" to BuildConfig.VERSION_NAME, "user_id" to user(c), "password" to SecretBox.get(c, PASSWORD))
        val a = try { http("$SITE/cgi/product_jqm2.pl", headers, form = form(fields)) } catch (e: SourceProblem) { return "Open Food Facts couldn't be reached. Nothing was sent. Try again later." }
        val o = runCatching { JSONObject(a.text) }.getOrNull()
        return if (a.code == 200 && o?.optInt("status") == 1) null else if (a.code in listOf(401, 403)) "Open Food Facts didn't accept your sign-in. Sign in again under Settings, Food, Food Databases." else "Open Food Facts didn't save it" + (o?.optString("status_verbose")?.take(100)?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: " (error ${a.code}). Try again later.")
    }
}

/** The account's own card, in Settings and where a food is shared. */
@Composable
fun ColumnScope.OpenFoodFactsSignIn(changed: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(OpenFoodFactsAccount.ready(context)) }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    if (on) {
        Fact("Signed in as", OpenFoodFactsAccount.user(context), Green)
        QuietButton("Sign Out", Modifier.fillMaxWidth()) { OpenFoodFactsAccount.signOut(context); on = false; changed() }
        return
    }
    Entry(user, { user = it; problem = null }, "Open Food Facts user name")
    Entry(password, { password = it; problem = null }, "Password", keyboard = KeyboardType.Password, transformation = PasswordVisualTransformation())
    problem?.let { Text(it, color = Orange, fontSize = 14.sp) }
    MainButton(if (busy) "Checking…" else "Sign In", Modifier.fillMaxWidth(), enabled = !busy && user.isNotBlank() && password.isNotEmpty()) { busy = true; scope.launch {
        problem = OpenFoodFactsAccount.signIn(context, user, password); busy = false
        if (problem == null) { password = ""; on = true; changed() }
    } }
    QuietButton("Create a Free Account", Modifier.fillMaxWidth(), icon = Ico.Launch) { openLink(context, "https://world.openfoodfacts.org/cgi/user.pl") }
    Caption("Encrypted on this phone and only ever sent to Open Food Facts. It isn't part of any backup.")
}

@Composable
fun FoodSharingCard() = Group {
    CardHead("Give Back to Open Food Facts", Green)
    Text("Optional. Scanning and searching never need an account. With your own, you can add foods you made from a label, so others find them too.", color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
    OpenFoodFactsSignIn()
}

/** Shows what would be sent, asks whether it matches the package, and says when the product is there already. */
@Composable
fun SharePanel(dao: FoodDao, food: FoodItem, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var signed by remember { mutableStateOf(OpenFoodFactsAccount.ready(context)) }
    var checked by remember { mutableStateOf(food.checked) }
    var replace by remember { mutableStateOf(false) }
    var there by remember { mutableStateOf<FoodItem?>(null) }
    var looked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val stop = shareProblem(food)
    LaunchedEffect(signed) { if (signed && stop == null) { there = attempt { FoodSources.remotes(context).filterIsInstance<OpenFoodFacts>().first().product(food.barcode!!)?.food }.getOrNull(); looked = true } }
    val ready = stop == null && signed && checked && looked && (there == null || replace) && !busy
    Panel("Share With Open Food Facts", close, listOfNotNull("Close" to close, if (stop != null || !signed) null else (if (busy) "Sending…" else "Send") to if (!ready) null else ({
        busy = true; problem = null
        scope.launch {
            // A food that was compared with its package isn't an estimate any longer
            val f = food.verified()
            problem = OpenFoodFactsAccount.send(context, f)
            busy = false
            if (problem == null) { dao.updateFood(f.copy(shared = System.currentTimeMillis())); toast(context, "Thank you. ${food.name} is on Open Food Facts now."); close() }
        }
    }))) {
        when {
            stop != null -> Text(stop, color = Ink, fontSize = 15.sp, lineHeight = 21.sp)
            !signed -> { Text("Sign in with your own Open Food Facts account to add ${food.name}. You only do this once.", color = Muted, fontSize = 14.sp); OpenFoodFactsSignIn { signed = OpenFoodFactsAccount.ready(context) } }
            else -> {
                val fields = shareFields(food)
                Fact("Barcode", food.barcode.orEmpty()); Fact("Name", listOf(food.brand, food.name).filter { it.isNotBlank() }.joinToString(" "))
                CardHead(if (fields["nutrition_data_per"] == "serving") "For One Serving, ${fields["serving_size"]}" else "For 100 ${if (food.ml) "ml" else "g"}", Gold)
                fields.keys.filter { it.startsWith("nutriment_") && it.endsWith("_unit") }.forEach { k -> k.removeSuffix("_unit").let { n -> Fact(n.removePrefix("nutriment_").replace("energy-kcal", "calories").replace('-', ' ').replaceFirstChar { it.uppercase() }, "${fields[n]} ${fields[k]}") } }
                there?.let { t -> Text("Open Food Facts already has this product, with ${t.macros(100.0, if (t.perServing) FoodUnit.SERVING else FoodUnit.GRAM).short()} for 100 ${if (t.ml) "ml" else "g"}. Yours is ${food.macros(100.0, if (food.perServing) FoodUnit.SERVING else FoodUnit.GRAM).short()}.", color = Gold, fontSize = 14.sp, lineHeight = 20.sp)
                    CheckRow("Replace their numbers with mine", replace, "Only when the package in your hand says so") { replace = it } }
                CheckRow("Every number matches the package", checked, "Others will rely on it") { checked = it }
                food.shared?.let { Caption("Sent before, on ${dayTitle(java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate())}.") }
                problem?.let { Text(it, color = Orange, fontSize = 14.sp) }
                Caption(if (!looked) "Looking whether they have it already…" else "It becomes public under your user name there, and anyone can correct it later.")
            }
        }
    }
}

/** The food once its numbers were compared with the package. What began as an AI's estimate is your own food from then on. */
fun FoodItem.verified(): FoodItem = if (source.byAi) copy(checked = true, source = FoodSource.LOCAL, note = "") else copy(checked = true)
