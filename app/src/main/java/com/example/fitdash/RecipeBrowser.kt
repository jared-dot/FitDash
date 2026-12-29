package com.example.fitdash

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray

/** What was typed as an address: a page when it looks like one, and otherwise a search for a recipe. */
fun webAddress(text: String): String? {
    val t = text.trim()
    if (t.isEmpty()) return null
    val bare = t.removePrefix("https://").removePrefix("http://")
    if (' ' !in t && Regex("^[^/?#]+\\.[a-z]{2,}(?::\\d+)?(?:[/?#].*)?$", RegexOption.IGNORE_CASE).matches(bare)) return "https://$bare"
    return "https://duckduckgo.com/?q=" + URLEncoder.encode(if ("recipe" in t.lowercase()) t else "$t recipe", "UTF-8")
}

private suspend fun WebView.said(script: String): String = suspendCancellableCoroutine { cont ->
    // The answer comes as JSON, so a string is in quotes
    evaluateJavascript(script) { r -> if (cont.isActive) cont.resume(runCatching { JSONArray("[$r]").optString(0) }.getOrDefault("")) } }

/** Reads the page that's open: the way it describes itself to search engines first, then its words, and last with an AI. */
private suspend fun WebView.readRecipePage(aiReady: Boolean, asking: () -> Unit): ReadRecipe {
    val link = url
    webRecipe(said("document.documentElement.outerHTML.slice(0, 4000000)"), link.orEmpty())?.takeIf { it.ingredients.isNotEmpty() }?.let { r -> return ReadRecipe(Recipe(r.saved, webIngredients(r)), fromSite(link, r.perServing != null)) }
    val words = said("(document.querySelector('article,main') || document.body).innerText.slice(0, 40000)")
    recipeFromText(words)?.takeIf { it.ingredients.size >= 3 && it.saved.steps != null }?.let { r -> return ReadRecipe(r.copy(saved = r.saved.copy(link = link)), fromSite(link, false)) }
    if (!aiReady || words.length < 80) throw SourceTrouble("There's no recipe on this page that FitDash can read. Open the recipe itself, not a list of them.")
    asking()
    return ReadRecipe(askRecipe(context, words, emptyList(), link), "Read by an AI. Compare it with the page before you save. The nutrition is its estimate.")
}

/** A small browser for one thing: open a recipe, tap Save This Recipe, and it's in the editor. Pages can't reach anything in FitDash. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun RecipeBrowser(aiReady: Boolean, back: () -> Unit, done: (ReadRecipe) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var typed by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf<String?>(null) }
    var loading by remember { mutableIntStateOf(100) }
    var busy by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var web by remember { mutableStateOf<WebView?>(null) }
    BackHandler { web.let { if (it != null && it.canGoBack()) it.goBack() else if (url != null) { url = null; problem = null } else back() } }
    fun open(text: String) { val to = webAddress(text) ?: return; focus.clearFocus(); problem = null; url = to; web?.loadUrl(to) }
    Page({
        TopBar("Find a Recipe", back, subtitle = url?.substringAfter("://")?.removePrefix("www.")?.substringBefore('/')) { if (url != null) IconBtn(Ico.Refresh, "Load again") { problem = null; web?.reload() } }
        SearchBar(typed, "Search or web address", Modifier.padding(bottom = 10.dp), { open(typed) }) { typed = it }
    }) {
        val page = url
        if (page == null) Column(Modifier.weight(1f).pageScroll().padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Empty(Ico.Search, "Any recipe on the web", "Search for a dish or type a site's address. When the recipe is open, tap Save This Recipe, and you can check it before it's saved.")
            GroupTitle("Ideas")
            Chips(listOf("High protein dinner", "Chicken adobo", "Overnight oats", "Meal prep bowls", "Low calorie dessert")) { i -> listOf("High protein dinner", "Chicken adobo", "Overnight oats", "Meal prep bowls", "Low calorie dessert")[i].let { typed = it; open(it) } }
            Caption("Searches go to DuckDuckGo. The sites you open can see that you visit them, as in any browser.")
        } else {
            Box(Modifier.weight(1f).fillMaxWidth().clip(CardShape)) {
                AndroidView({ c -> WebView(c).apply {
                    // Recipe sites need scripts. Files, other apps and FitDash itself stay out of their reach.
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.setGeolocationEnabled(false)
                    settings.setSupportMultipleWindows(false)
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    webViewClient = object : WebViewClient() {
                        /** Only web pages. A link into an app store or another app does nothing. */
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            if (request.url.scheme == "https") return false
                            if (request.url.scheme == "http" && request.isForMainFrame) view.loadUrl(request.url.buildUpon().scheme("https").build().toString())
                            return true
                        }
                        override fun onPageStarted(view: WebView, at: String, icon: Bitmap?) { if (at.startsWith("https://")) url = at; problem = null }
                    }
                    webChromeClient = object : WebChromeClient() { override fun onProgressChanged(view: WebView, percent: Int) { loading = percent } }
                    loadUrl(page)
                    web = this
                } }, Modifier.fillMaxSize(), onRelease = { web = null; it.stopLoading(); it.destroy() })
                if (loading < 100) Bar(loading / 100f, Accent, Modifier.align(Alignment.TopCenter).fillMaxWidth().height(3.dp))
            }
            Column(Modifier.padding(top = 10.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                problem?.let { Text(it, color = Orange, fontSize = 14.sp) }
                MainButton(busy ?: "Save This Recipe", Modifier.fillMaxWidth(), enabled = busy == null) {
                    val w = web ?: return@MainButton
                    busy = "Reading…"; problem = null
                    scope.launch {
                        attempt { w.readRecipePage(aiReady) { busy = "Asking ${AiSetup.first(context)?.preset?.short ?: "the AI"}…" } }.onSuccess { done(it) }.onFailure { problem = it.message ?: unexpected(it) }
                        busy = null
                    }
                }
            }
        }
    }
}
