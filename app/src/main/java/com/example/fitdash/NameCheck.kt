package com.example.fitdash

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException

/** Logged names that neither you, the rules nor an earlier answer has settled. Empty once every name has a row, so nothing is asked twice. */
fun namesToAsk(sets: List<SetEntry>, saved: Map<String, ExerciseMapping>): List<String> =
    sets.filter { it.done }.map { it.exercise }.distinctBy { mappingKey(it) }.filter { it.isNotBlank() && saved[mappingKey(it)] == null && ruleFor(it) == null }

/** The AI's take on one name. `canonical` is only ever offered as a merge. */
data class NameAnswer(val name: String, val canonical: String, val mapping: ExerciseMapping, val role: SessionRole?)

/** A role hint only counts when the name really says so, because it takes sets out of the strength level. */
private val saysRole = Regex("\\b(back ?-?off|light|volume|accessory|main|heavy|top set)\\b", RegexOption.IGNORE_CASE)

/** Reads the AI's answer for `names`. A name it didn't place is saved as UNSURE, so it isn't sent again. */
fun readNames(text: String, names: List<String>): List<NameAnswer> {
    val rows = try {
        val results = JSONObject(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1)).getJSONArray("results")
        (0 until results.length()).map { results.getJSONObject(it) }.associateBy { it.optInt("n") }
    } catch (e: Exception) {
        throw IOException("The AI sent an answer the app couldn't read. Try again.")
    }
    return names.mapIndexed { i, name ->
        val row = rows[i + 1]
        val core = Core.entries.firstOrNull { it.name == row?.optString("lift") }
        val lift = core?.name ?: if (row?.optString("lift") == OTHER) OTHER else UNSURE
        val movement = Movement.entries.firstOrNull { core != null && it.name == row?.optString("movement") }
        NameAnswer(name, row?.optString("name")?.trim().orEmpty().take(60).ifEmpty { name },
            ExerciseMapping(mappingKey(name), lift, core?.variant(row?.optString("variant").orEmpty())?.id.orEmpty(), BY_GEMINI, movement?.name.orEmpty()),
            SessionRole.entries.firstOrNull { it != SessionRole.NONE && it.name == row?.optString("role") && saysRole.containsMatchIn(name) })
    }
}

/** Asks the AI about new exercise names once and saves the answers. Runs apart from the screens, so leaving one doesn't stop it. */
object NameCheck {
    private val scope = backgroundScope(Dispatchers.Main)
    var running by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var failedAt = 0L

    /** After a failure this waits half an hour, unless you tap the button. */
    fun start(c: Context, dao: SetDao, again: Boolean = false) {
        if (running || AiSetup.first(c) == null || (!again && System.currentTimeMillis() - failedAt < 30 * 60_000L)) return
        running = true
        scope.launch {
            try {
                if (again) dao.forgetUnsure()
                // Read here, because the screen's copy may not have loaded yet
                val sets = dao.snapshot()
                val names = namesToAsk(sets, dao.mappingSnapshot().associateBy { it.name }).take(40)
                if (names.isNotEmpty()) {
                    val known = sets.map { it.exercise }.distinct().filter { it !in names }.take(120)
                    val answers = Coach.classify(c, names, known)
                    dao.fillAliases(answers.filter { it.canonical != it.name }.map { ExerciseAlias(it.name, it.canonical, it.role, BY_GEMINI) })
                    answers.forEach { a -> a.role?.let { dao.hintRole(a.name, it) } }
                    // Last, because a saved mapping is what says a name is done
                    dao.fillMappings(answers.map { it.mapping })
                }
                error = null
                failedAt = 0L
            } catch (e: IOException) {
                error = e.message
                failedAt = System.currentTimeMillis()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = unexpected(e)
                failedAt = System.currentTimeMillis()
            } finally {
                running = false
            }
        }
    }
}
