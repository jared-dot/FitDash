package com.example.fitdash

import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Labels the way text recognition hands them over, with its usual mistakes in them. */
class LabelTest {
    private fun read(text: String) = readLabel(text.trimIndent().lines())
    private fun check(l: NutritionLabel, serving: String, amount: Double?, ml: Boolean, kcal: Double?, fat: Double?, carbs: Double?, protein: Double?) =
        assertEquals(NutritionLabel(serving, amount, ml, kcal, fat, carbs, protein), l.copy(more = emptyMap()))

    // ---- Canadian labels, in both languages ----

    @Test fun `the bilingual label`() {
        check(read("""
            Nutrition Facts
            Valeur nutritive
            Per 1 cup (240 mL) / pour 1 tasse (240 mL)
            Calories 210 % Daily Value*
            % valeur quotidienne*
            Fat / Lipides 8 g 11 %
            Saturated / saturés 1 g 5 %
            + Trans / trans 0 g
            Carbohydrate / Glucides 27 g
            Fibre / Fibres 4 g 14 %
            Sugars / Sucres 12 g 12 %
            Protein / Protéines 12 g
            Cholesterol / Cholestérol 0 mg
            Sodium 120 mg 5 %
            Potassium 400 mg 9 %
            Calcium 300 mg 23 %
            Iron / Fer 1.5 mg 8 %
            *5% or less is a little, 15% or more is a lot"""), "1 cup", 240.0, true, 210.0, 8.0, 27.0, 12.0)
    }

    @Test fun `the older one with two sizes, both words for calories and decimals`() {
        check(read("""
            Nutrition Facts
            Valeur nutritive
            Per 125 mL (87 g) / par 125 mL (87 g)
            Amount % Daily Value
            Teneur % valeur quotidienne
            Calories / Calories 80
            Fat / Lipides 0.5 g 1 %
            Saturated / saturés 0 g
            + Trans / trans 0 g 0 %
            Cholesterol / Cholestérol 0 mg
            Sodium / Sodium 0 mg 0 %
            Carbohydrate / Glucides 18 g 6 %
            Fibre / Fibres 2 g 8 %
            Sugars / Sucres 2 g
            Protein / Protéines 3 g"""), "125 mL", 87.0, false, 80.0, 0.5, 18.0, 3.0)
    }

    @Test fun `French comes first, with a comma in the number`() {
        check(read("""
            Valeur nutritive
            Nutrition Facts
            pour 3/4 tasse (175 g)
            Per 3/4 cup (175 g)
            Calories 130
            Lipides / Fat 2,5 g 3 %
            saturés / Saturated 1,5 g
            Glucides / Carbohydrate 17 g
            Protéines / Protein 11 g"""), "3/4 tasse", 175.0, false, 130.0, 2.5, 17.0, 11.0)
    }

    @Test fun `the wide one has two things in a row`() {
        check(read("""
            Nutrition Facts Valeur nutritive Per 2 cookies (30 g) pour 2 biscuits (30 g)
            Calories 140 Fat / Lipides 6 g 8 % Carbohydrate / Glucides 20 g
            Saturated / saturés 3 g Fibre / Fibres 1 g Protein / Protéines 2 g
            + Trans / trans 0 g 15 % Sugars / Sucres 9 g 9 % Sodium 95 mg 4 %"""), "2 cookies", 30.0, false, 140.0, 6.0, 20.0, 2.0)
    }

    // ---- American labels ----

    @Test fun `the American label`() {
        check(read("""
            Nutrition Facts
            8 servings per container
            Serving size 2/3 cup (55g)
            Amount per serving
            Calories 230
            % Daily Value*
            Total Fat 8g 10%
            Saturated Fat 1g 5%
            Trans Fat 0g
            Cholesterol 0mg 0%
            Sodium 160mg 7%
            Total Carbohydrate 37g 13%
            Dietary Fiber 4g 14%
            Total Sugars 12g
            Includes 10g Added Sugars 20%
            Protein 3g
            Vitamin D 2mcg 10%
            * The % Daily Value (DV) tells you how much a nutrient in a serving of food contributes to a daily diet. 2,000 calories a day is used for general nutrition advice."""),
            "2/3 cup", 55.0, false, 230.0, 8.0, 37.0, 3.0)
    }

    @Test fun `the one from before 2016 has calories from fat and a table at the end`() {
        check(read("""
            Nutrition Facts
            Serving Size 1 scoop (32 g)
            Servings Per Container about 28
            Amount Per Serving
            Calories 120 Calories from Fat 10
            Total Fat 1g 2%
            Saturated Fat 0.5g 3%
            Total Carb. 3g 1%
            Protein 24g 48%
            Calories: 2,000 2,500
            Total Fat Less than 65g 80g"""), "1 scoop", 32.0, false, 120.0, 1.0, 3.0, 24.0)
    }

    @Test fun `a small package has it all in one paragraph`() {
        check(read("""
            Nutrition Facts Serv. size 1 bar (40g), Servings: 1, Amount per serving:
            Calories 190, Total Fat 9g (12% DV), Sat. Fat 3g (15% DV), Trans Fat 0g,
            Cholest. 5mg (2% DV), Sodium 150mg (7% DV), Total Carb. 16g (6% DV),
            Fiber 7g (25% DV), Total Sugars 5g (Incl. 4g Added Sugars, 8% DV), Protein 15g"""), "1 bar", 40.0, false, 190.0, 9.0, 16.0, 15.0)
    }

    @Test fun `two columns mean the first one`() {
        check(read("""
            2 servings per container
            Serving size 1 cup (245g)
            Per serving Per container
            Calories 220 440
            Total Fat 5g 6% 10g 13%
            Total Carbohydrate 35g 13% 70g 25%
            Protein 9g 18g"""), "1 cup", 245.0, false, 220.0, 5.0, 35.0, 9.0)
    }

    // ---- What goes wrong ----

    @Test fun `a g that looks like a 9 or a q, and an O for zero`() {
        // 8g, 27g, 12g and (55g), every one of them read wrong
        val l = read("""
            Serving size 2/3 cup (559)
            Calories 228
            Total Fat 89 10%
            Saturated Fat Og
            Total Carbohydrate 279 10%
            Protein 12q""")
        check(l, "2/3 cup", 55.0, false, 228.0, 8.0, 27.0, 12.0)
        // A real 9 stays when the calories say so
        check(read("Calories 81\nTotal Fat 9\nTotal Carbohydrate 0g\nProtein Og"), "", null, false, 81.0, 9.0, 0.0, 0.0)
        assertEquals("less than a gram is about half of one", 0.5, read("Calories 5\nProtein less than 1g").protein!!, 0.0); assertEquals(0.5, read("Calories 5\nProtein / Protéines moins de 1 g").protein!!, 0.0)
        assertEquals("milligrams are grams too", 0.5, read("Calories 5\nProtein 500 mg").protein!!, 0.0)
    }

    @Test fun `what isn't there stays empty`() {
        val l = read("Per 1 can (355 mL)\nCalories 140\nTotal Carbohydrate\nSodium 45 mg")
        check(l, "1 can", 355.0, true, 140.0, null, null, null); assertFalse(l.complete); assertTrue(l.anything)
        assertFalse(read("INGREDIENTS: WHEAT FLOUR, SUGAR, PALM OIL, 2% MILK, SOY PROTEIN\nBest before 2027 MR 14\nwww.example.com").anything); assertFalse(readLabel(emptyList()).anything)
        assertNull("more fat than food", read("Serving size 1 cup (30g)\nCalories 100\nTotal Fat 85g").fat)
        assertNull("a daily limit is no serving", read("*Percent Daily Values are based on a diet of\ncalories 2000 a day").kcal)
    }

    // ---- Where the lines are ----

    /** A label as lines of their own: names on the left, numbers far to the right, and everything turned by `angle` degrees. */
    private fun lines(angle: Double, vararg rows: Triple<Float, String, String>): List<TextLine> = rows.toList().flatMap { (y, name, number) ->
        fun line(text: String, x: Float, tall: Float): TextLine {
            val wide = text.length * tall * 0.5f
            val a = Math.toRadians(angle)
            val corners = listOf(x to y - tall / 2, x + wide to y - tall / 2, x to y + tall / 2, x + wide to y + tall / 2).map { (px, py) -> (px * cos(a) - py * sin(a)).toFloat() to (px * sin(a) + py * cos(a)).toFloat() }
            return TextLine(text, corners.minOf { it.first }, corners.minOf { it.second }, corners.maxOf { it.first }, corners.maxOf { it.second }, angle.toFloat())
        }
        // Calories are printed much larger than their name
        listOfNotNull(line(name, 40f, 30f), number.takeIf { it.isNotEmpty() }?.let { line(it, 420f, if (name == "Calories") 64f else 30f) })
    }.shuffled(java.util.Random(4))

    @Test fun `names and numbers in separate lines find each other, also at an angle`() {
        for (angle in listOf(0.0, 4.0, -7.0)) {
            val rows = labelRows(lines(angle, Triple(60f, "Serving size", "1 cup (228g)"), Triple(130f, "Calories", "280"), Triple(200f, "Total Fat 9g", "12%"), Triple(240f, "Saturated Fat 4.5g", "23%"), Triple(280f, "Total Carbohydrate 34g", "12%"), Triple(320f, "Total Sugars 6g", ""), Triple(360f, "Protein 15g", "")))
            assertEquals("at $angle", listOf("Serving size 1 cup (228g)", "Calories 280", "Total Fat 9g 12%"), rows.take(3))
            check(readLabel(rows), "1 cup", 228.0, false, 280.0, 9.0, 34.0, 15.0)
        }
        assertEquals(emptyList<String>(), labelRows(emptyList()))
    }

    // ---- From several pictures to a food ----

    @Test fun `a number counts once it was read twice`() {
        val good = NutritionLabel("1 cup", 240.0, true, 210.0, 8.0, 27.0, 12.0)
        val reader = LabelReader()
        reader.add(good.copy(kcal = 270.0, protein = null)); assertFalse(reader.settled)
        reader.add(NutritionLabel()); assertEquals("a picture of nothing doesn't count", 1, reader.pictures)
        reader.add(good); assertFalse("calories disagree and protein was seen once", reader.settled)
        reader.add(good); assertTrue(reader.settled); assertEquals(good, reader.label)
    }

    @Test fun `the label becomes a food with its barcode`() {
        val base = FoodItem(name = "Oat Drink", brand = "Earth's Own", barcode = "0626027811502", source = FoodSource.LOCAL, kcal = 0.0, protein = null, carbs = null, fat = null)
        val f = NutritionLabel("1 cup", 250.0, true, 125.0, 5.0, 16.0, 4.0).food(base)
        assertEquals(listOf("Oat Drink", "Earth's Own", "0626027811502", 50.0, 1.6, 6.4, 2.0), listOf(f.name, f.brand, f.barcode, f.kcal, f.protein, f.carbs, f.fat)); assertTrue(f.mine && f.ml && !f.perServing)
        assertEquals("1 cup (250 ml)", f.unitLabel(FoodUnit.SERVING)); assertEquals(125.0, f.macros(1.0, FoodUnit.SERVING).kcal, 1e-9)
        // Without a weight it can only be counted by the serving
        val bun = NutritionLabel("1 bun", null, false, 150.0, 2.0, 28.0, 5.0).food(base)
        assertTrue(bun.perServing); assertEquals(150.0, bun.macros(1.0, FoodUnit.SERVING).kcal, 0.0); assertEquals("1 bun", bun.unitLabel(FoodUnit.SERVING))
    }
}
