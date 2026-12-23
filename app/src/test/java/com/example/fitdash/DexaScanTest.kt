package com.example.fitdash

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** The numbers are from a real report: 152.6 lbs, with 105.4 lean, 42.4 fat and 4.9 bone. */
class DexaScanTest {
    private fun lbs(value: Double) = MassInput(value, MassUnit.LBS)
    private fun percent(value: Double) = MassInput(value, MassUnit.PERCENT)
    private fun parts(lean: MassInput, fat: MassInput, bone: MassInput) = mapOf(Part.LEAN to lean, Part.FAT to fat, Part.BONE to bone)
    private fun wrong(total: Double?, input: Map<Part, MassInput>) = checkScan(total, input) as ScanCheck.Wrong
    private val report = BodyScan(1, "2026-10-10", 152.6, 105.4, 42.4, 4.9)

    @Test fun `pounds and percent convert both ways`() {
        assertEquals(69.1, percentOfTotal(105.4, 152.6), .05); assertEquals(105.4, lbsOfTotal(69.1, 152.6), 1e-9)
        assertEquals(42.4, lbsOfTotal(27.8, 152.6), 1e-9); assertEquals(4.9, lbsOfTotal(3.2, 152.6), 1e-9)
        assertEquals("105.4 lbs = 69.1%", lbs(105.4).both(152.6)); assertEquals("69.1% = 105.4 lbs", percent(69.1).both(152.6))
        assertEquals(105.4, percent(69.1).lbs(152.6), 1e-9); assertEquals(105.4, lbs(105.4).lbs(152.6), 0.0)
    }

    @Test fun `percentages and fat-free mass come from the pounds`() {
        assertEquals(27.8, report.fatPercent!!, .05); assertEquals(69.1, report.leanSoftTissuePercent!!, .05); assertEquals(3.2, report.bonePercent!!, .05)
        assertEquals(110.3, report.fatFreeMassLbs!!, 1e-9)
        assertNull(scanProblem(report))
        // Bone not filled in: it stays blank, and fat-free mass is the total minus fat
        val noBone = report.copy(boneLbs = null)
        assertNull(noBone.bonePercent); assertEquals(110.2, noBone.fatFreeMassLbs!!, 1e-9); assertNull(scanProblem(noBone))
        assertNull(BodyScan(1, "2024-01-01", null, null, null, null, "", 25.0).fatFreeMassLbs)
    }

    @Test fun `69,1 lbs of lean is rejected and suggested as a percentage`() {
        val check = wrong(152.6, parts(lbs(69.1), lbs(42.4), lbs(4.9)))
        assertEquals("Lean, fat and bone add up to 116.4 lbs, but the total is 152.6 lbs. They have to be within 1 lb.", check.message)
        assertEquals(DidYouMean(setOf(Part.LEAN), "Did you mean 69.1%? That's 105.4 lbs.", "Yes, use 69.1%"), check.hint)
        // Saying yes fixes it
        assertEquals(105.4, (checkScan(152.6, parts(percent(69.1), lbs(42.4), lbs(4.9))) as ScanCheck.Fine).lbs.getValue(Part.LEAN), 1e-9)
    }

    @Test fun `105,4 + 42,4 + 4,9 is accepted for the same scan`() {
        assertEquals(mapOf(Part.LEAN to 105.4, Part.FAT to 42.4, Part.BONE to 4.9), (checkScan(152.6, parts(lbs(105.4), lbs(42.4), lbs(4.9))) as ScanCheck.Fine).lbs)
    }

    @Test fun `the parts have to be within a pound of the total`() {
        // The sum is 152.7
        for ((total, fine) in listOf(151.7 to true, 153.7 to true, 151.6 to false, 153.8 to false))
            assertEquals("$total", fine, checkScan(total, parts(lbs(105.4), lbs(42.4), lbs(4.9))) is ScanCheck.Fine)
        assertTrue(checkScan(152.6, parts(percent(69.1), percent(27.8), percent(3.2))) is ScanCheck.Fine)
        assertEquals("Enter bone. Bone is on your report too, often as BMC.", wrong(152.6, parts(lbs(105.4), lbs(42.4), lbs(4.9)) - Part.BONE).message)
        assertEquals("Enter fat and lean soft tissue.", wrong(152.6, mapOf(Part.BONE to lbs(4.9))).message)
        assertTrue("total weight" in wrong(null, parts(lbs(105.4), lbs(42.4), lbs(4.9))).message)
        assertTrue("more than 0" in wrong(152.6, parts(lbs(110.2), lbs(42.4), lbs(0.0))).message)
        assertTrue("aren't swapped" in wrong(152.6, parts(lbs(30.0), lbs(117.7), lbs(4.9))).message)
    }

    @Test fun `the suggestion only appears when percentages would fit`() {
        assertEquals("Did you mean 27.8%? That's 42.4 lbs.", wrong(152.6, parts(lbs(105.4), lbs(27.8), lbs(4.9))).hint!!.text)
        assertEquals("Did you mean 3.2%? That's 4.9 lbs.", wrong(152.6, parts(lbs(105.4), lbs(42.4), lbs(3.2))).hint!!.text)
        assertEquals("Did you mean 27.8%, 69.1% and 3.2%? That's 42.4, 105.4 and 4.9 lbs.", wrong(152.6, parts(lbs(69.1), lbs(27.8), lbs(3.2))).hint!!.text)
        assertNull(wrong(152.6, parts(lbs(90.0), lbs(42.4), lbs(4.9))).hint)
        // Already a percentage, so there's nothing to suggest
        assertNull(wrong(152.6, parts(percent(60.0), lbs(42.4), lbs(4.9))).hint)
    }

    @Test fun `a goal weight is checked against the goal body fat`() {
        assertEquals(125.3, weightAtBodyFat(110.3, 12.0), .05)
        assertEquals("12% is about 125 lbs at your current fat-free mass.", goalCheck(140.0, 12.0, report.fatFreeMassLbs))
        assertEquals("15% is about 130 lbs at your current fat-free mass.", goalCheck(120.0, 15.0, report.fatFreeMassLbs))
        // Within 3 lbs of 125.3 either way
        for ((goal, shown) in listOf(128.3 to false, 128.4 to true, 122.4 to false, 122.3 to true)) assertEquals("$goal", shown, goalCheck(goal, 12.0, 110.3) != null)
        assertNull(goalCheck(null, 12.0, 110.3)); assertNull(goalCheck(140.0, null, 110.3)); assertNull(goalCheck(140.0, 12.0, null))
    }

    @Test fun `the coach gets every part with its unit`() {
        assertEquals("total weight 152.6 lbs (calculated by the scanner, not weighed), lean soft tissue 105.4 lbs (69.1%), fat 42.4 lbs (27.8%), bone 4.9 lbs (3.2%), fat-free mass 110.3 lbs", scanExport(report))
        val mistyped = scanExport(report.copy(leanSoftTissueLbs = 69.1, boneLbs = null))
        assertFalse("69.1" in mistyped); assertTrue("bone not given" in mistyped)
    }

    private val oldTable = "CREATE TABLE `BodyScan` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL, `weight` REAL, `fat` REAL NOT NULL, `lean` REAL, `notes` TEXT NOT NULL)"

    private fun Connection.scans() = createStatement().executeQuery("SELECT * FROM BodyScan ORDER BY id").let { r ->
        fun real(name: String) = r.getDouble(name).takeIf { !r.wasNull() }
        buildList { while (r.next()) add(BodyScan(r.getLong("id"), r.getString("date"), real("totalWeightLbs"), real("leanSoftTissueLbs"), real("fatLbs"), real("boneLbs"), r.getString("notes"), real("oldFatPercent"))) }
    }

    @Test fun `the migration keeps every scan and leaves bone blank`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            val run = db.createStatement()
            run.execute(oldTable)
            run.execute("INSERT INTO BodyScan VALUES (3, '2026-10-10', 152.6, 27.8, 69.1, 'Rexall'), (5, '2025-01-12', 180.0, 29.6, NULL, ''), (9, '2024-02-02', NULL, 31.5, 120.0, 'no weight')")
            scansToPounds.forEach { run.execute(it) }
            val (typo, plain, weightless) = db.scans()
            // The mistyped lean stays as it was, and is pointed out instead of changed
            assertEquals(listOf(3L, "2026-10-10", 152.6, 69.1, null, "Rexall", null), listOf(typo.id, typo.date, typo.totalWeightLbs, typo.leanSoftTissueLbs, typo.boneLbs, typo.notes, typo.oldFatPercent))
            assertEquals(27.8, typo.fatPercent!!, 1e-9); assertEquals("Lean soft tissue looks like a percentage: 69.1% would be 105.4 lbs.", scanProblem(typo)); assertEquals(110.2, typo.fatFreeMassLbs!!, .05)
            assertEquals(53.28, plain.fatLbs!!, 1e-9); assertNull(plain.leanSoftTissueLbs); assertNull(plain.boneLbs); assertNull(scanProblem(plain))
            // Without a weight there are no pounds, so its percentage is kept
            assertEquals(31.5, weightless.fatPercent!!, 0.0); assertNull(weightless.fatLbs); assertEquals(120.0, weightless.leanSoftTissueLbs!!, 0.0)
            // New scans carry on counting after the old ones
            run.execute("INSERT INTO BodyScan (date, notes) VALUES ('2026-12-22', '')"); assertEquals(10L, db.scans().last().id)
        }
    }

    @Test fun `older backups are converted the same way`() {
        val old = JSONObject("""{"id": 3, "date": "2026-10-10", "weight": 152.6, "fat": 27.8, "lean": 105.4, "notes": "Rexall"}""")
        val row = scanRowToPounds(old)
        assertEquals(setOf("id", "date", "notes", "totalWeightLbs", "fatLbs", "leanSoftTissueLbs"), row.keys().asSequence().toSet())
        assertEquals(42.4, row.getDouble("fatLbs"), .05); assertEquals("Rexall", row.getString("notes"))
        assertEquals(31.5, scanRowToPounds(JSONObject("""{"id": 9, "date": "2024-02-02", "fat": 31.5, "notes": ""}""")).getDouble("oldFatPercent"), 0.0)
        // One from this version is left alone
        assertTrue(row === scanRowToPounds(row))
    }
}
