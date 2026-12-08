@file:OptIn(ExperimentalMaterial3Api::class)

package dev.ohaiibuzzle.polygons

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray

/** A page fetch_page couldn't read on its own; the user gets past the wall, then shares what's on screen. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(url: String, onDone: (String?) -> Unit) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var title by remember { mutableStateOf(url) }
    BackHandler { web?.takeIf { it.canGoBack() }?.goBack() ?: onDone(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { onDone(null) }) { Icon(Icons.Filled.Close, "Close without sharing") } },
                actions = {
                    TextButton(onClick = {
                        // evaluateJavascript hands back the string JSON-encoded.
                        web?.evaluateJavascript("document.body ? document.body.innerText : ''") { onDone(JSONArray("[$it]").optString(0)) }
                    }) { Text("Share page") }
                },
            )
        },
    ) { pad ->
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    // Captcha widgets run in third-party frames; the cookies they set keep the wall down next time.
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, u: String?) { title = view.title?.ifBlank { null } ?: u.orEmpty() }
                    }
                    loadUrl(url)
                    web = this
                }
            },
            onRelease = { it.destroy() },
            modifier = Modifier.padding(pad).fillMaxSize(),
        )
    }
}
