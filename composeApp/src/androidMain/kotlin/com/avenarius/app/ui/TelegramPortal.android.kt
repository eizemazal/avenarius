// patch25: fork-portal v3
package com.avenarius.app.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import java.util.concurrent.Executor

@Composable
actual fun rememberTelegramLauncher(): TelegramLauncher {
    val ctx = LocalContext.current
    return remember(ctx) {
        object : TelegramLauncher {
            // startActivity не зависит от видимости пакетов: если приложения нет, будет исключение.
            private fun start(uri: String): Boolean = runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                if (ctx !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
            }.isSuccess

            override fun launchApp(): Boolean = start("tg://resolve")

            override fun openInstallPage(): Boolean =
                start("market://details?id=org.telegram.messenger") || start("https://telegram.org/android")
        }
    }
}

@Composable
actual fun rememberForkStore(): ForkStore {
    val ctx = LocalContext.current
    return remember(ctx) {
        val prefs = ctx.getSharedPreferences("avenarius_fork", Context.MODE_PRIVATE)
        object : ForkStore {
            override fun getString(key: String): String? = prefs.getString(key, null)

            override fun putString(key: String, value: String) {
                prefs.edit().putString(key, value).apply()
            }
        }
    }
}

@Composable
actual fun PortalBackHandler(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
}

/** Прокси действует на все WebView приложения, поэтому ставим/снимаем его перед созданием страницы. */
fun applyProxy(proxy: String) {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return
    runCatching {
        val controller = ProxyController.getInstance()
        if (proxy.isBlank()) {
            controller.clearProxyOverride(Executor { it.run() }, Runnable { })
        } else {
            val cfg = ProxyConfig.Builder().addProxyRule(proxy.trim()).addDirect().build()
            controller.setProxyOverride(cfg, Executor { it.run() }, Runnable { })
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
actual fun PortalWebView(
    url: String,
    proxy: String,
    modifier: Modifier,
    onLoaded: () -> Unit,
    onError: (String) -> Unit,
    onProgress: (Int) -> Unit,
    onUrl: (String) -> Unit,
    onClose: () -> Unit,
) {
    val holder = remember { arrayOfNulls<WebView>(1) }
    val loaded = rememberUpdatedState(onLoaded)
    val errored = rememberUpdatedState(onError)
    val progressCb = rememberUpdatedState(onProgress)
    val urlCb = rememberUpdatedState(onUrl)
    BackHandler {
        val w = holder[0]
        if (w != null && w.canGoBack()) w.goBack() else onClose()
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            applyProxy(proxy)
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                settings.javaScriptCanOpenWindowsAutomatically = true
                settings.mediaPlaybackRequiresUserGesture = false
                // Обычный Chrome-подобный User-Agent: без пометок WebView сайты (в т.ч. Telegram Web) ведут себя надёжнее.
                val defaultAgent = settings.userAgentString ?: ""
                settings.userAgentString = defaultAgent.replace("; wv", "").replace("Version/4.0 ", "")
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webViewClient = object : WebViewClient() {
                    private var failed = false

                    override fun onPageStarted(view: WebView?, pageUrl: String?, favicon: Bitmap?) {
                        if (pageUrl != null) urlCb.value(pageUrl)
                    }

                    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                        if (request?.isForMainFrame == true && !failed) {
                            failed = true
                            errored.value(error?.description?.toString() ?: "ошибка сети")
                        }
                    }

                    override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                        val code = errorResponse?.statusCode ?: 0
                        if (request?.isForMainFrame == true && !failed && code >= 400) {
                            failed = true
                            errored.value("HTTP " + code)
                        }
                    }

                    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                        handler?.cancel()
                        if (!failed) {
                            failed = true
                            errored.value("ошибка сертификата SSL (код " + (error?.primaryError ?: -1) + ")")
                        }
                    }

                    override fun onPageFinished(view: WebView?, pageUrl: String?) {
                        if (!failed) loaded.value()
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        progressCb.value(newProgress)
                    }
                }
                holder[0] = this
                loadUrl(url)
            }
        },
        onRelease = {
            holder[0] = null
            it.destroy()
        },
    )
}
