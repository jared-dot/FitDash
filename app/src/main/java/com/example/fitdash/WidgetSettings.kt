package com.example.fitdash

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Build
import android.util.SizeF
import android.widget.FrameLayout
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.health.connect.client.PermissionController

/** Glass look with a live preview, buttons to add each widget, and background updates. Changes reach placed widgets as they are made. */
@Composable
fun ColumnScope.WidgetSettings(resumes: Int) {
    val context = LocalContext.current
    val p = prefs(context)
    var look by remember { mutableStateOf(glassLook(p)) }
    fun save(next: GlassLook) {
        look = next
        p.edit().putInt("glass_style", next.style).putInt("glass_opacity", next.opacity).apply()
        Widgets.refresh(context)
    }
    val stats by produceState<List<Stat>?>(null, resumes) { value = Widgets.load(context.applicationContext) }
    // The wallpaper itself is off limits to apps, but its main colors aren't
    val backdrop = remember(resumes) {
        val w = wallpaperColors(context)
        val own: List<Color> = if (w == null || Build.VERSION.SDK_INT < 27) emptyList() else listOfNotNull(w.primaryColor, w.secondaryColor, w.tertiaryColor).map { Color(it.toArgb()) }
        if (own.isEmpty()) listOf(Color(0xFFFF7A59), Color(0xFFC2417C), Color(0xFF3B2A7A)) else if (own.size == 1) own + own else own
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(172.dp).clip(SmallShape).background(Brush.linearGradient(backdrop)).padding(10.dp)
        .semantics { contentDescription = "Widget preview" }) {
        val size = SizeF(maxWidth.value, maxHeight.value)
        stats?.let { s ->
            AndroidView({ FrameLayout(it) }, Modifier.fillMaxSize()) { frame ->
                frame.removeAllViews()
                frame.addView(Widgets.build(context, ALL, size, s, look, darkGlass(context, look.style), taps = false).apply(context.applicationContext, frame))
            }
        }
    }
    Text("A preview on your wallpaper's main colors. On the home screen the real wallpaper shows through.", color = Muted, fontSize = 13.sp)
    Segments(listOf("Auto", "Light", "Dark"), look.style) { save(look.copy(style = it)) }
    if (look.style == 0) Text("Auto picks light glass on a bright wallpaper and dark glass on any other.", color = Muted, fontSize = 13.sp)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Widget Glass Opacity", Modifier.weight(1f), color = Ink, fontSize = 16.sp)
        Text("${look.opacity}%", color = Muted, fontSize = 15.sp)
    }
    Slider(look.opacity.toFloat(), { save(look.copy(opacity = it.toInt())) }, Modifier.semantics { contentDescription = "Widget Glass Opacity" }, valueRange = 0f..100f,
        colors = SliderDefaults.colors(thumbColor = Toggle, activeTrackColor = Accent, inactiveTrackColor = Track))

    Rule()
    val manager = AppWidgetManager.getInstance(context)
    if (manager.isRequestPinAppWidgetSupported) {
        fun add(kind: Int) { manager.requestPinAppWidget(ComponentName(context, Widgets.kinds.first { it.first == kind }.second), null, null) }
        MainButton("Add 4-in-1 Widget", Modifier.fillMaxWidth()) { add(ALL) }
        listOf(listOf(0 to "Strength", 1 to "Steps"), listOf(2 to "Sleep", 3 to "Nutrition")).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { (kind, name) -> QuietButton(name, Modifier.weight(1f), icon = Ico.Plus) { add(kind) } } }
        }
    }
    Text("You can also hold an empty spot on your home screen, tap Widgets and find FitDash. Hold a placed widget to resize it.", color = Muted, fontSize = 13.sp)

    if (p.getBoolean("live", false) && Health.available(context)) {
        Rule()
        var allowed by remember { mutableStateOf<Boolean?>(null) }
        LaunchedEffect(resumes) { allowed = runCatching { Health.inBackground(context) }.getOrDefault(false) }
        val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { allowed = Health.BACKGROUND in it }
        when {
            allowed == true -> Text("Steps, sleep and food refresh in the background about every 30 minutes.", color = Green, fontSize = 14.sp)
            allowed == false && Health.backgroundOffered(context) -> {
                Text("Steps, sleep and food on widgets change when you open FitDash. Allow background access to refresh them about every 30 minutes.", color = Muted, fontSize = 13.sp)
                QuietButton("Allow Background Updates", Modifier.fillMaxWidth(), icon = Ico.Refresh) { ask.go(context, setOf(Health.BACKGROUND)) }
            }
            allowed == false -> Text("This phone's Health Connect can't share data in the background, so steps, sleep and food on widgets change when you open FitDash.", color = Muted, fontSize = 13.sp)
        }
    }
}
