package com.example.fitdash

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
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
        // The button sits next to the name, so it shows without scrolling
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Built by $MAKER", Modifier.weight(1f), color = Ink, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
            QuietButton("Support on Ko-fi", icon = Ico.Launch) { openLink(context, KO_FI) }
        }
        Text("With thanks to Haze, Inter and Lora, to Open Food Facts, USDA and fatsecret for food data, and to FitNotes, SparkyFitness and MuscleWiki for inspiration.", color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
    }
}
