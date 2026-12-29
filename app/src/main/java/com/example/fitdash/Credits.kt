package com.example.fitdash

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

const val MAKER = "Jared Alasa-as"
const val KO_FI = "https://ko-fi.com/jarednazarethalasaas"

/** What FitDash is built with and what it learned from. */
val THANKS = listOf(
    "Open source" to "Haze by Chris Banes for the glass (Apache 2.0), and the Inter and Lora typefaces (SIL Open Font License).",
    "Food data" to "Open Food Facts (ODbL), USDA FoodData Central and fatsecret.",
    "Inspirations" to "FitNotes for the workout log, SparkyFitness for keeping it all in one place, and MuscleWiki for body maps that are easy to read. FitDash isn't connected with any of them, and shares no code or artwork with them."
)

/** The quiet end of the setup guide, under the summary: who made this, what it stands on, and a way to say thanks. */
@Composable
fun CreditsNote() {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Rule()
        Text("Built by $MAKER", Modifier.padding(top = 4.dp), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Text("With thanks to Haze, Inter and Lora, to Open Food Facts, USDA and fatsecret for food data, and to FitNotes, SparkyFitness and MuscleWiki for inspiration. FitDash is free. If it helps you, a coffee keeps it going.", color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
        QuietButton("Support on Ko-fi", icon = Ico.Launch) { openLink(context, KO_FI) }
    }
}
