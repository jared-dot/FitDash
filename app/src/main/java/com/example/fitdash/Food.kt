package com.example.fitdash

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import kotlin.math.roundToInt

/** The meal it probably is, by the hour. */
fun mealAt(hour: Int): Meal = Meals.at(hour)

/** Where a food's numbers came from. */
enum class FoodSource(val label: String) { LOCAL("My Food"), OFF("Open Food Facts"), USDA("USDA"), FATSECRET("FatSecret"), GEMINI("Gemini Est."), PHOTO("Gemini"), PASTE("AI Paste"), RECIPE("Recipe"), HEALTH("Health Connect"), IMPORT("Imported"),
    OPENROUTER("OpenRouter"), GROQ("Groq"), OLLAMA("Ollama");
    /** Estimated by an AI, so it gets the violet badge and its assumptions are shown. */
    val byAi get() = this in setOf(GEMINI, PHOTO, PASTE, OPENROUTER, GROQ, OLLAMA)
}

enum class FoodUnit { GRAM, HUNDRED, SERVING }

data class Macros(val kcal: Double = 0.0, val protein: Double = 0.0, val carbs: Double = 0.0, val fat: Double = 0.0) {
    operator fun plus(o: Macros) = Macros(kcal + o.kcal, protein + o.protein, carbs + o.carbs, fat + o.fat)
    operator fun times(x: Double) = Macros(kcal * x, protein * x, carbs * x, fat * x)
    /** Calories the macros add up to, at 4, 4 and 9 per gram. */
    val fromMacros get() = protein * 4 + carbs * 4 + fat * 9
}

fun Iterable<Macros>.total(): Macros = fold(Macros()) { a, b -> a + b }

/**
 * A food in the form every source is turned into: numbers per 100 g, or per 100 ml when `ml` is set. Some FatSecret foods and meals only
 * come per serving with no weight. Those have `perServing` set, and their numbers are for one serving.
 * A null macro is unknown, which isn't the same as zero. `id` is 0 until it's saved on this phone.
 */
@Entity
data class FoodItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String, val brand: String = "", val barcode: String? = null, val source: FoodSource, val sourceId: String = "",
    val kcal: Double, val protein: Double?, val carbs: Double?, val fat: Double?,
    val perServing: Boolean = false, val servingGrams: Double? = null, val servingText: String = "", val ml: Boolean = false,
    /** Made or edited by you, so it shows under My Foods and no database result replaces it. */
    val mine: Boolean = false, val note: String = "",
    val lastUsed: Long = 0, val uses: Int = 0, val lastAmount: Double? = null, val lastUnit: FoodUnit? = null,
    /** Everything it can be counted in as JSON, when that's more than its one serving. The one in use is in `servingText` and `servingGrams`. */
    val servings: String? = null,
    /** What else its source lists, per 100 like the rest, as JSON. See Nutrients.kt. The allergens are as in `offAllergens`. */
    val nutrients: String? = null, val ingredients: String? = null, val allergens: String? = null,
    /** You compared its numbers with the package. Only then can it go to Open Food Facts, and `shared` is when it did. */
    @ColumnInfo(defaultValue = "0") val checked: Boolean = false, val shared: Long? = null
) {
    val macros get() = Macros(kcal, protein ?: 0.0, carbs ?: 0.0, fat ?: 0.0)
    val complete get() = protein != null && carbs != null && fat != null
    private val g get() = if (ml) "ml" else "g"

    val units: List<FoodUnit> get() = if (perServing) listOf(FoodUnit.SERVING) else listOfNotNull(FoodUnit.SERVING.takeIf { servingGrams != null }, FoodUnit.HUNDRED, FoodUnit.GRAM)

    /** The same with every unit of its own, for the list to pick from. */
    val sizes: List<Size> get() = if (servings == null || perServing) units.map { Size(it) } else sizesOf(readServings(servings))
    fun sizeLabel(s: Size): String = if (s.serving != null) s.label else unitLabel(s.unit)

    fun unitLabel(unit: FoodUnit): String = when (unit) {
        FoodUnit.GRAM -> "1 $g"
        FoodUnit.HUNDRED -> "100 $g"
        FoodUnit.SERVING -> {
            counted?.let { return Size(FoodUnit.SERVING, it).label }
            val weight = servingGrams?.let { "${fmt(tenth(it))} $g" }
            // Many labels already say the weight, such as "1 cup (150 g)"
            if (servingText.isBlank()) "1 serving" + (weight?.let { " ($it)" } ?: "")
            else if (weight == null || Regex("\\d\\s*($g|gram)", RegexOption.IGNORE_CASE).containsMatchIn(servingText)) servingText else "$servingText ($weight)"
        }
    }

    fun grams(amount: Double, unit: FoodUnit): Double? = when (unit) {
        FoodUnit.GRAM -> amount
        FoodUnit.HUNDRED -> amount * 100
        FoodUnit.SERVING -> servingGrams?.let { it * amount }
    }

    fun macros(amount: Double, unit: FoodUnit): Macros = if (perServing) macros * amount else macros * ((grams(amount, unit) ?: 0.0) / 100)

    /** What one tap on + logs: the same as last time, or else one serving, or 100 g. */
    val usual: Pair<Double, FoodUnit> get() = if (lastAmount != null && lastUnit in units) lastAmount to lastUnit!! else 1.0 to units.first()

    /** "150 g", "2 × 1 cup (240 ml)" */
    fun amountText(amount: Double, unit: FoodUnit): String = when (unit) {
        FoodUnit.GRAM -> "${fmt(amount)} $g"
        FoodUnit.HUNDRED -> "${fmt(amount * 100)} $g"
        FoodUnit.SERVING -> counted?.let { countText(amount, it) } ?: if (amount == 1.0) unitLabel(unit) else "${fmt(amount)} × ${unitLabel(unit)}"
    }
}

fun tenth(x: Double) = Math.round(x * 10) / 10.0

/** Something eaten. The numbers are copied in, so editing or deleting the food later doesn't change the past. */
@Entity
data class FoodLogEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: String, val meal: Meal, val name: String, val brand: String = "", val source: FoodSource,
    val foodId: Long? = null, val recipeId: Long? = null, val amount: Double, val unit: FoodUnit, val amountText: String, val grams: Double? = null,
    val kcal: Double, val protein: Double, val carbs: Double, val fat: Double, val note: String = "", val at: Long = 0,
    /** The import it came with, or 0 for what you logged here. Imported entries are never written to Health Connect. */
    val run: Long = 0,
    /** For AI meals: whether the weight came from a scale or was measured against a hand or an object, and how sure the AI was. */
    val basis: WeightBasis? = null, val confidence: Confidence? = null,
    /**
     * What the portion weighed as it was served, and what of it wasn't eaten, such as bones. The numbers above stay as they were logged.
     * `originalGrams` is the same as `grams`, except for foods that come without a weight, where you typed it in.
     */
    val originalGrams: Double? = grams, @ColumnInfo(defaultValue = "0") val wasteGrams: Double = 0.0, val wasteNote: String? = null,
    /** How much of `originalGrams` is bones or anything else inedible that the numbers above already leave out. Null when nobody said. */
    val inedibleGrams: Double? = null,
    /** What `wasteGrams` is: bones, food that wasn't eaten, or both. */
    val wasteKind: WasteKind? = null,
    /** What you typed along with the meal for the AI, so another estimate starts from the same words. */
    val mealNote: String? = null,
    /** The meal's photo, by its file name in the app's own folder. Foods from one meal share it. Null when there was none, or it isn't kept any more. */
    val localImageUri: String? = null,
    /** What the food can be counted in as JSON, and which of those `amount` is in. Null for entries in grams, or with a label's own serving. */
    val servings: String? = null, val counted: String? = null,
    /** Its other nutrients for the amount as logged, and the photo it was estimated from. Foods with the same `scan` were on one plate. */
    val nutrients: String? = null, val scan: String? = null
) {
    /** Null for entries without a weight. */
    val served get() = originalGrams ?: grams
    val netGrams get() = netGrams(served, waste)
    /** As logged, before anything was taken off. For a food with bones that's the part that can be eaten. */
    val logged get() = Macros(kcal, protein, carbs, fat)
    /** What was eaten. This is what counts for the day. */
    val macros get() = logged * eatenShare(served, waste)
    val waste get() = Waste(wasteGrams, wasteNote, served, wasteKind, inedibleGrams)
}

enum class DishKind { RECIPE, MEAL }

/** A dish made of several foods. Its totals are worked out from the ingredients. */
@Entity
data class SavedRecipe(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val servings: Double = 1.0, val lastUsed: Long = 0, val uses: Int = 0,
    /** Set when one of its amounts was estimated without a scale, so logging it again still says so. */
    val basis: WeightBasis? = null,
    /** Minutes, the instructions with one step a line, tags with commas between them, and the page it was imported from. */
    val prep: Int? = null, val cook: Int? = null, val steps: String? = null, val tags: String? = null, val link: String? = null,
    /** A recipe is cooked and logged by the serving. A meal is several foods that are often eaten together, and they go into the diary one by one. */
    @ColumnInfo(defaultValue = "RECIPE") val kind: DishKind = DishKind.RECIPE) {
    val labels get() = tags.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

@Entity
data class RecipeIngredient(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val recipeId: Long, val position: Int, val foodId: Long? = null, val name: String,
    val amountText: String, val grams: Double? = null, val kcal: Double, val protein: Double, val carbs: Double, val fat: Double,
    val nutrients: String? = null, /** An AI estimated its numbers. */ @ColumnInfo(defaultValue = "0") val guessed: Boolean = false
) {
    val macros get() = Macros(kcal, protein, carbs, fat)
}

/** The note a recipe's portion takes into the diary when some of its ingredients are estimates. */
const val PARTLY_AI = "Some of its numbers are an AI's estimate."
val FoodLogEntry.guessed get() = source.byAi || note == PARTLY_AI

data class Recipe(val saved: SavedRecipe, val ingredients: List<RecipeIngredient>) {
    val meal get() = saved.kind == DishKind.MEAL
    val total get() = ingredients.map { it.macros }.total()
    val perServing get() = total * (1 / saved.servings.coerceAtLeast(0.01))
    /** Null as soon as one ingredient has no weight. */
    val servingGrams: Double? get() = ingredients.map { it.grams ?: return null }.sum().takeIf { it > 0 }?.div(saved.servings.coerceAtLeast(0.01))
    /** Lets a recipe be logged like any other food. */
    val food get() = perServing.let { m -> FoodItem(name = saved.name, source = FoodSource.RECIPE, sourceId = "${saved.id}", kcal = m.kcal, protein = m.protein, carbs = m.carbs, fat = m.fat,
        perServing = true, servingGrams = servingGrams, uses = saved.uses, lastUsed = saved.lastUsed, note = if (ingredients.any { it.guessed }) PARTLY_AI else "", nutrients = sumKnown(ingredients.map { readNutrition(it.nutrients) }).scaledBy(1 / saved.servings.coerceAtLeast(0.01)).json()) }
}

/** One day's totals from the food diary. */
data class DayFood(val date: String, val kcal: Double, val protein: Double, val carbs: Double, val fat: Double, val items: Int) {
    val macros get() = Macros(kcal, protein, carbs, fat)
}

@Dao
interface FoodDao {
    @Query("SELECT * FROM FoodLogEntry WHERE date = :date ORDER BY at, id") fun entries(date: String): Flow<List<FoodLogEntry>>
    @Query("SELECT * FROM FoodLogEntry WHERE date >= :from AND date <= :to ORDER BY date, at, id") fun entriesBetween(from: String, to: String): Flow<List<FoodLogEntry>>
    @Query("SELECT * FROM FoodLogEntry WHERE date = :date AND meal = :meal ORDER BY at, id") suspend fun entriesOf(date: String, meal: Meal): List<FoodLogEntry>
    @Query("SELECT * FROM FoodLogEntry WHERE date >= :from ORDER BY date DESC, at, id") suspend fun entriesSince(from: String): List<FoodLogEntry>
    @Query(DAY_TOTALS) fun totals(): Flow<List<DayFood>>
    @Query(DAY_TOTALS) suspend fun totalsNow(): List<DayFood>
    @Insert suspend fun log(entries: List<FoodLogEntry>)
    /** Finds the row by its id. Returns how many were changed, which is 0 when it's gone. */
    @Update suspend fun updateEntry(entry: FoodLogEntry): Int
    @Query("SELECT * FROM FoodLogEntry WHERE id = :id") suspend fun entry(id: Long): FoodLogEntry?
    @Delete suspend fun deleteEntries(entries: List<FoodLogEntry>)
    @Query("UPDATE FoodLogEntry SET date = :date, meal = :meal WHERE id IN (:ids)") suspend fun placeEntries(ids: List<Long>, date: String, meal: Meal)
    @Query("UPDATE MealDraft SET date = :date, meal = :meal WHERE entryId IN (:ids) AND status != 'LOGGED'") suspend fun placeDrafts(ids: List<Long>, date: String, meal: Meal)
    /** Puts foods in another meal or on another day. They stay the same rows, so nothing about them is lost, and only the ones asked for move. */
    @Transaction suspend fun move(ids: List<Long>, date: String, meal: Meal) { placeEntries(ids, date, meal); placeDrafts(ids, date, meal) }
    @Query("SELECT * FROM FoodLogEntry WHERE name = :name ORDER BY date DESC, id DESC LIMIT 12") suspend fun historyOf(name: String): List<FoodLogEntry>
    @Query("SELECT * FROM FoodLogEntry WHERE name LIKE '%' || :text || '%' ORDER BY date DESC, id DESC LIMIT 20") suspend fun findLogged(text: String): List<FoodLogEntry>
    @Query("SELECT * FROM FoodLogEntry WHERE date >= :from AND date <= :to ORDER BY date, at, id") suspend fun entriesIn(from: String, to: String): List<FoodLogEntry>

    @Query("SELECT * FROM FoodItem") fun foods(): Flow<List<FoodItem>>
    @Query("SELECT * FROM FoodItem") suspend fun foodsNow(): List<FoodItem>
    @Insert suspend fun addFood(food: FoodItem): Long
    @Update suspend fun updateFood(food: FoodItem)
    @Delete suspend fun deleteFood(food: FoodItem)

    @Query("SELECT * FROM SavedRecipe") fun recipes(): Flow<List<SavedRecipe>>
    @Query("SELECT * FROM RecipeIngredient ORDER BY recipeId, position, id") fun ingredients(): Flow<List<RecipeIngredient>>
    @Query("SELECT * FROM SavedRecipe WHERE id = :id") suspend fun recipe(id: Long): SavedRecipe?
    @Query("SELECT * FROM RecipeIngredient WHERE recipeId = :id ORDER BY position, id") suspend fun ingredientsOf(id: Long): List<RecipeIngredient>
    @Insert suspend fun addRecipe(recipe: SavedRecipe): Long
    @Update suspend fun updateRecipe(recipe: SavedRecipe)
    @Query("DELETE FROM SavedRecipe WHERE id = :id") suspend fun deleteRecipe(id: Long)
    @Insert suspend fun addIngredients(ingredients: List<RecipeIngredient>)
    @Query("DELETE FROM RecipeIngredient WHERE recipeId = :recipeId") suspend fun clearIngredients(recipeId: Long)

    /** Keeps one copy of each food. A food that's already saved is updated, and one you edited keeps your numbers. */
    @Transaction
    suspend fun keep(food: FoodItem): FoodItem {
        val old = foodsNow().firstOrNull { if (food.id > 0) it.id == food.id else sameFood(it, food) } ?: return food.copy(id = addFood(food.copy(id = 0)))
        val kept = if (old.mine && !food.mine) old.copy(lastUsed = maxOf(old.lastUsed, food.lastUsed), uses = maxOf(old.uses, food.uses), lastAmount = food.lastAmount ?: old.lastAmount, lastUnit = food.lastUnit ?: old.lastUnit)
            else food.copy(id = old.id)
        updateFood(kept)
        return kept
    }

    /** Logs a food and remembers it, with its amount, for the next search and for Recent. */
    @Transaction
    suspend fun logFood(food: FoodItem, amount: Double, unit: FoodUnit, date: String, meal: Meal, now: Long) {
        if (food.source == FoodSource.RECIPE) {
            val id = food.sourceId.toLongOrNull()
            log(listOf(entryOf(food, amount, unit, date, meal, now).copy(foodId = null, recipeId = id, basis = id?.let { recipeBasis(it) })))
            if (id != null) usedRecipe(id, now)
        } else {
            val saved = keep(food.copy(lastUsed = now, uses = food.uses + 1, lastAmount = amount, lastUnit = unit))
            log(listOf(entryOf(saved, amount, unit, date, meal, now)))
        }
    }
    /** Takes a food out of Recent. One of your own stays in My Foods, and any other can be searched for again. What you logged with it stays as it is. */
    suspend fun forget(food: FoodItem) { if (food.mine) updateFood(food.copy(lastUsed = 0, uses = 0)) else deleteFood(food) }
    @Query("SELECT basis FROM SavedRecipe WHERE id = :id") suspend fun recipeBasis(id: Long): WeightBasis?
    @Query("UPDATE SavedRecipe SET lastUsed = :now, uses = uses + 1 WHERE id = :id") suspend fun usedRecipe(id: Long, now: Long)

    /** A reviewed meal, and its recipe if it's worth keeping. Both are saved, or neither is. */
    @Transaction
    suspend fun logMeal(entries: List<FoodLogEntry>, recipe: SavedRecipe?, ingredients: List<RecipeIngredient>) {
        // Several foods from one plate stay together, and two plates at one meal stay apart
        val scan = if (entries.size > 1) java.util.UUID.randomUUID().toString() else null
        log(entries.map { if (it.scan == null) it.copy(scan = scan) else it })
        if (recipe != null) saveRecipe(recipe, ingredients)
    }

    // Meals waiting for an estimate. None of these queries feed a day's totals.
    @Query("SELECT * FROM MealDraft WHERE status != 'LOGGED' ORDER BY date DESC, createdAt DESC") fun drafts(): Flow<List<MealDraft>>
    /** Meals of this day that aren't counted yet. Another estimate for a food in the diary doesn't belong to them, because the food counts already. */
    @Query("SELECT COUNT(*) FROM MealDraft WHERE status != 'LOGGED' AND food IS NULL AND date = :date") fun draftCount(date: String): Flow<Int>
    /** The ones an AI was asked about, first come first served. */
    @Query("SELECT * FROM MealDraft WHERE status = 'PENDING' AND asked IS NOT NULL ORDER BY asked, id") suspend fun askedDrafts(): List<MealDraft>
    @Query("DELETE FROM MealDraft WHERE entryId = :entry AND status != 'LOGGED'") suspend fun deleteDraftsOf(entry: Long)
    @Query("SELECT * FROM MealDraft WHERE id = :id") suspend fun draft(id: Long): MealDraft?
    @Query("SELECT photo FROM MealDraft WHERE photo IS NOT NULL UNION SELECT afterPhoto FROM MealDraft WHERE afterPhoto IS NOT NULL") suspend fun draftPhotos(): List<String>
    @Query("SELECT localImageUri FROM FoodLogEntry WHERE localImageUri IS NOT NULL") suspend fun loggedPhotos(): List<String>
    /** `today` as in the diary, such as 2026-12-23. Everything before it lets go of its photo, and keeps its numbers. */
    @Query("UPDATE FoodLogEntry SET localImageUri = NULL WHERE localImageUri IS NOT NULL AND date < :today") suspend fun forgetPhotos(today: String): Int
    @Insert suspend fun addDraft(draft: MealDraft): Long
    @Update suspend fun updateDraft(draft: MealDraft)
    @Query("DELETE FROM MealDraft WHERE id = :id") suspend fun deleteDraft(id: Long)
    @Query("DELETE FROM MealDraft WHERE status = 'LOGGED' AND loggedAt < :before") suspend fun dropLogged(before: Long)

    /** Works on the draft as it is now, so an answer that arrives late can't undo what happened meanwhile. */
    @Transaction
    suspend fun changeDraft(id: Long, change: (MealDraft) -> MealDraft): MealDraft? = draft(id)?.let { old -> change(old).also { if (it != old) updateDraft(it) } }

    /** Moves a checked draft into the diary. False if it's gone or was logged already, so a double tap can't log it twice. */
    @Transaction
    suspend fun logDraft(id: Long, items: List<MealItem>, meal: Meal, recipe: SavedRecipe?, now: Long, keepPhoto: Boolean): Boolean {
        val d = draft(id)?.takeIf { it.status == DraftStatus.PARSED } ?: return false
        logMeal(draftEntries(d, items, meal, d.photo.takeIf { keepPhoto }), recipe, mealIngredients(items))
        updateDraft(d.copy(meal = meal).logged(now))
        return true
    }

    /** Puts a food up for another estimate. A newer question takes the place of an older one about the same food. */
    @Transaction
    suspend fun askAgain(draft: MealDraft): Long { draft.entryId?.let { deleteDraftsOf(it) }; return addDraft(draft) }

    /** Gives a food in the diary the numbers of its checked estimate. False if either is gone, or it was done already. */
    @Transaction
    suspend fun replaceWith(id: Long, item: MealItem, meal: Meal, now: Long, keepPhoto: Boolean): Boolean {
        val d = draft(id)?.takeIf { it.status == DraftStatus.PARSED } ?: return false
        val e = d.entryId?.let { entry(it) } ?: return false
        updateEntry(e.reestimated(item, d.source ?: FoodSource.PASTE, meal, d.photo.takeIf { keepPhoto }, d.note))
        updateDraft(d.logged(now))
        return true
    }

    /** Puts every food of a saved meal into the diary, as one plate. */
    @Transaction
    suspend fun logSavedMeal(r: Recipe, foods: List<FoodItem>, date: String, meal: Meal, now: Long) { log(mealFoods(r, foods, date, meal, now)); usedRecipe(r.saved.id, now) }

    @Transaction
    suspend fun saveRecipe(recipe: SavedRecipe, ingredients: List<RecipeIngredient>): Long {
        val id = if (recipe.id == 0L) addRecipe(recipe) else recipe.id.also { updateRecipe(recipe); clearIngredients(it) }
        addIngredients(ingredients.mapIndexed { i, x -> x.copy(id = 0, recipeId = id, position = i) })
        return id
    }
}

fun entryOf(food: FoodItem, amount: Double, unit: FoodUnit, date: String, meal: Meal, now: Long): FoodLogEntry = food.macros(amount, unit).let { m ->
    FoodLogEntry(date = date, meal = meal, name = food.name, brand = food.brand, source = food.source, foodId = food.id.takeIf { it > 0 }, amount = amount, unit = unit,
        amountText = food.amountText(amount, unit), grams = food.grams(amount, unit), kcal = m.kcal, protein = m.protein, carbs = m.carbs, fat = m.fat, note = food.note, at = now,
        servings = food.servings, counted = food.counted?.label.takeIf { unit == FoodUnit.SERVING }, nutrients = food.nutrientsIn(amount, unit)) }

fun ingredientOf(food: FoodItem, amount: Double, unit: FoodUnit): RecipeIngredient = food.macros(amount, unit).let { m ->
    RecipeIngredient(recipeId = 0, position = 0, foodId = food.id.takeIf { it > 0 }, name = food.name, amountText = food.amountText(amount, unit), grams = food.grams(amount, unit),
        kcal = m.kcal, protein = m.protein, carbs = m.carbs, fat = m.fat, nutrients = food.nutrientsIn(amount, unit), guessed = food.source.byAi || food.note == PARTLY_AI) }

/** The food behind a logged entry, rebuilt from the entry itself, so its amount can be changed even if the food is gone. */
fun foodOf(e: FoodLogEntry): FoodItem {
    val one = e.amount.takeIf { it > 0 } ?: 1.0
    val serving = if (e.unit == FoodUnit.SERVING) e.amountText.substringAfter(" × ") else ""
    fun food(m: Macros, perServing: Boolean, grams: Double?) = FoodItem(name = e.name, brand = e.brand, source = e.source, kcal = m.kcal, protein = m.protein, carbs = m.carbs, fat = m.fat,
        perServing = perServing, servingGrams = grams, servingText = serving, ml = e.amountText.endsWith(" ml") || serving.endsWith("ml)"), note = e.note,
        nutrients = readNutrition(e.nutrients).scaledBy(if (perServing) 1 / one else 100 / e.grams!!).json())
    // Its own units come along, also while it's in grams, so it can always go back to pieces
    val own = if (e.grams == null || e.grams <= 0 || e.recipeId != null) emptyList() else readServings(e.servings)
    if (own.isNotEmpty()) return food(e.logged * (100 / e.grams!!), false, null).copy(servings = e.servings, ml = false).having(Size(FoodUnit.SERVING, own.firstOrNull { it.label == e.counted } ?: own.first()))
    return if (e.grams == null || e.grams <= 0 || e.recipeId != null) food(e.logged * (1 / one), true, e.grams?.div(one))
        else food(e.logged * (100 / e.grams), false, if (e.unit == FoodUnit.SERVING) e.grams / one else null)
}

/** A logged entry as part of a recipe, without the bones or what was left over. */
fun ingredientOf(e: FoodLogEntry): RecipeIngredient = e.macros.let { m ->
    RecipeIngredient(recipeId = 0, position = 0, foodId = e.foodId, name = e.name, amountText = e.netGrams?.takeIf { e.waste.uneaten > 0 }?.let { "${fmt(tenth(it))} g" } ?: e.amountText, grams = e.netGrams, kcal = m.kcal, protein = m.protein, carbs = m.carbs, fat = m.fat, nutrients = e.nutrition.json(), guessed = e.guessed) }

/** The foods of a saved meal as diary entries of their own, so each can still be changed or taken out. */
fun mealFoods(r: Recipe, foods: List<FoodItem>, date: String, meal: Meal, now: Long): List<FoodLogEntry> {
    val plate = if (r.ingredients.size > 1) java.util.UUID.randomUUID().toString() else null
    return r.ingredients.map { i ->
        val f = foods.firstOrNull { it.id == i.foodId }
        FoodLogEntry(date = date, meal = meal, name = i.name, brand = f?.brand.orEmpty(), source = f?.source ?: if (i.guessed) FoodSource.PASTE else FoodSource.LOCAL, foodId = i.foodId, amount = i.grams?.takeIf { it > 0 } ?: 1.0, unit = if ((i.grams ?: 0.0) > 0) FoodUnit.GRAM else FoodUnit.SERVING,
            amountText = i.amountText.ifBlank { "1 serving" }.let { if ((i.grams ?: 0.0) > 0) it else if (" × " in it) it else "1 × $it" }, grams = i.grams?.takeIf { it > 0 }, kcal = i.kcal, protein = i.protein, carbs = i.carbs, fat = i.fat, at = now, nutrients = i.nutrients, scan = plate, basis = r.saved.basis)
    }
}

/** The same entries for another day or meal. */
fun copyEntries(entries: List<FoodLogEntry>, date: String, meal: Meal?, now: Long): List<FoodLogEntry> {
    // A copied plate is a plate of its own, so deleting one never reaches the other
    val plates = entries.mapNotNull { it.scan }.distinct().associateWith { java.util.UUID.randomUUID().toString() }
    return entries.map { it.copy(id = 0, date = date, meal = meal ?: it.meal, at = now, run = 0, localImageUri = null, scan = plates[it.scan]) }
}

/** Foods logged before, newest first. */
fun recentFoods(foods: List<FoodItem>): List<FoodItem> = foods.filter { it.lastUsed > 0 }.sortedByDescending { it.lastUsed }

// ---- FitDash's own diary comes before Health Connect ----

/** A day's numbers and where they're from. */
data class DayNutrition(val macros: Macros, val fromFitDash: Boolean)

/** The diary decides as soon as it has one entry for the date. Health Connect only fills days with none, and the two are never added up. */
fun nutritionOn(local: DayFood?, health: Macros?): DayNutrition =
    if (local != null && local.items > 0) DayNutrition(local.macros, true) else DayNutrition(health ?: Macros(), false)

/** Health Connect's numbers for one of the last 8 days, or null for an older day. `d` must not have had the diary laid over it. */
fun healthOn(d: Day, date: LocalDate, today: LocalDate): Macros? {
    if (date == today) return Macros(d.kcal.toDouble(), d.protein.toDouble(), d.carbs.toDouble(), d.fat.toDouble())
    val ago = (today.toEpochDay() - date.toEpochDay()).toInt()
    fun at(list: List<Int>) = list.getOrNull(list.lastIndex - ago)?.toDouble()
    return if (ago < 0) null else at(d.kcalDays)?.let { Macros(it, at(d.proteinDays) ?: 0.0, at(d.carbDays) ?: 0.0, at(d.fatDays) ?: 0.0) }
}

/** Lays the diary over what Health Connect reported, day by day, so the cards, averages, streak, coach and widgets all agree. */
fun Day.withDiary(diary: Map<String, DayFood>, today: LocalDate): Day {
    if (diary.values.none { it.items > 0 }) return this
    val dates = (7 downTo 0).map { today.minusDays(it.toLong()) }
    val days = dates.map { nutritionOn(diary["$it"], healthOn(this, it, today)) }
    val logged = foodDaysAgo.toSet()
    val met = (59 downTo 0).map { ago -> (diary["${today.minusDays(ago.toLong())}"]?.items ?: 0) > 0 || ago in logged }
    val now = days.last().macros
    return copy(kcal = now.kcal.roundToInt(), protein = now.protein.roundToInt(), carbs = now.carbs.roundToInt(), fat = now.fat.roundToInt(),
        kcalDays = days.map { it.macros.kcal.roundToInt() }, proteinDays = days.map { it.macros.protein.roundToInt() },
        carbDays = days.map { it.macros.carbs.roundToInt() }, fatDays = days.map { it.macros.fat.roundToInt() },
        logStreak = maxOf(currentStreak(met), if (diary["$today"] == null) logStreak else 0), foodFromFitDash = days.last().fromFitDash)
}

// ---- Database upgrade to version 7 ----

val foodTables = listOf(
    "CREATE TABLE IF NOT EXISTS `FoodItem` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `brand` TEXT NOT NULL, `barcode` TEXT, `source` TEXT NOT NULL, `sourceId` TEXT NOT NULL, " +
        "`kcal` REAL NOT NULL, `protein` REAL, `carbs` REAL, `fat` REAL, `perServing` INTEGER NOT NULL, `servingGrams` REAL, `servingText` TEXT NOT NULL, `ml` INTEGER NOT NULL, `mine` INTEGER NOT NULL, " +
        "`note` TEXT NOT NULL, `lastUsed` INTEGER NOT NULL, `uses` INTEGER NOT NULL, `lastAmount` REAL, `lastUnit` TEXT)",
    "CREATE TABLE IF NOT EXISTS `FoodLogEntry` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL, `meal` TEXT NOT NULL, `name` TEXT NOT NULL, `brand` TEXT NOT NULL, `source` TEXT NOT NULL, " +
        "`foodId` INTEGER, `recipeId` INTEGER, `amount` REAL NOT NULL, `unit` TEXT NOT NULL, `amountText` TEXT NOT NULL, `grams` REAL, `kcal` REAL NOT NULL, `protein` REAL NOT NULL, `carbs` REAL NOT NULL, " +
        "`fat` REAL NOT NULL, `note` TEXT NOT NULL, `at` INTEGER NOT NULL, `run` INTEGER NOT NULL, `basis` TEXT, `confidence` TEXT)",
    "CREATE TABLE IF NOT EXISTS `SavedRecipe` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `servings` REAL NOT NULL, `lastUsed` INTEGER NOT NULL, `uses` INTEGER NOT NULL, `basis` TEXT)",
    "CREATE TABLE IF NOT EXISTS `RecipeIngredient` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `recipeId` INTEGER NOT NULL, `position` INTEGER NOT NULL, `foodId` INTEGER, `name` TEXT NOT NULL, " +
        "`amountText` TEXT NOT NULL, `grams` REAL, `kcal` REAL NOT NULL, `protein` REAL NOT NULL, `carbs` REAL NOT NULL, `fat` REAL NOT NULL)")

/**
 * Version 6 only exists in the DEXA build (0.6.4), which keeps scans in pounds with bone. This version still uses the older columns, so the
 * full scans are set aside as they are, for the DEXA build to pick up again, and a copy in the older form is made for here.
 */
val dexaScansAside = listOf(
    "ALTER TABLE `BodyScan` RENAME TO `BodyScanInPounds`",
    "CREATE TABLE IF NOT EXISTS `BodyScan` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL, `weight` REAL, `fat` REAL NOT NULL, `lean` REAL, `notes` TEXT NOT NULL)",
    "INSERT INTO `BodyScan` (`id`, `date`, `weight`, `fat`, `lean`, `notes`) SELECT `id`, `date`, `totalWeightLbs`, COALESCE(`oldFatPercent`, `fatLbs` * 100.0 / `totalWeightLbs`, 0), `leanSoftTissueLbs`, `notes` FROM `BodyScanInPounds`")
