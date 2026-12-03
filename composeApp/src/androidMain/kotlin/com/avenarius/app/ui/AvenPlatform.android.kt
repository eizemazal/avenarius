// patch22: aven-hub
package com.avenarius.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

internal fun avenShareIntent(text: String): Intent {
    val send = Intent(Intent.ACTION_SEND)
    send.type = "text/plain"
    send.putExtra(Intent.EXTRA_TEXT, text)
    val chooser = Intent.createChooser(send, "Отправить через")
    chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return chooser
}

/** Срабатывает в назначенное время и показывает уведомление; нажатие открывает выбор приложения с готовым текстом. */
class AvenSchedWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    @SuppressLint("MissingPermission")
    override fun doWork(): Result {
        val id = inputData.getLong("id", 0L)
        val app = applicationContext
        val text = app.getSharedPreferences("aven_sched", Context.MODE_PRIVATE).getString("t" + id, null)
            ?: return Result.success()
        val channel = "aven_sched"
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = app.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(channel, "Отложенные сообщения", NotificationManager.IMPORTANCE_HIGH))
        }
        val code = (id % Int.MAX_VALUE).toInt()
        val pi = PendingIntent.getActivity(app, code, avenShareIntent(text), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(app, channel)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("Пора отправить сообщение")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        NotificationManagerCompat.from(app).notify(code, n)
        return Result.success()
    }
}

@Composable
actual fun rememberAvenPlatform(): AvenPlatform {
    val ctx = LocalContext.current
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return remember(ctx) {
        object : AvenPlatform {
            private val app: Context = ctx.applicationContext

            override fun now(): Long = System.currentTimeMillis()

            override fun pget(key: String, def: String): String =
                app.getSharedPreferences("aven_prefs", Context.MODE_PRIVATE).getString(key, def) ?: def

            override fun pput(key: String, value: String) {
                app.getSharedPreferences("aven_prefs", Context.MODE_PRIVATE).edit().putString(key, value).apply()
            }

            override fun scheduleSend(id: Long, text: String, atMillis: Long) {
                app.getSharedPreferences("aven_sched", Context.MODE_PRIVATE).edit().putString("t" + id, text).apply()
                val delay = maxOf(0L, atMillis - System.currentTimeMillis())
                val req = OneTimeWorkRequestBuilder<AvenSchedWorker>()
                    .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                    .setInputData(workDataOf("id" to id))
                    .build()
                WorkManager.getInstance(app).enqueueUniqueWork("aven_" + id, ExistingWorkPolicy.REPLACE, req)
            }

            override fun cancelScheduled(id: Long) {
                WorkManager.getInstance(app).cancelUniqueWork("aven_" + id)
                app.getSharedPreferences("aven_sched", Context.MODE_PRIVATE).edit().remove("t" + id).apply()
            }

            override fun shareText(text: String): Boolean = runCatching {
                val i = avenShareIntent(text)
                if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
            }.isSuccess

            override fun requestNotifications() {
                if (Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    runCatching { permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                }
            }

            override fun openExternal(url: String): Boolean = runCatching {
                val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
            }.isSuccess
        }
    }
}

/** Общие настройки WebView для Telegram Web и браузера: Chrome-подобный User-Agent, БД, куки. */
@SuppressLint("SetJavaScriptEnabled")
internal fun configureWeb(w: WebView) {
    val s = w.settings
    s.javaScriptEnabled = true
    s.domStorageEnabled = true
    s.databaseEnabled = true
    s.javaScriptCanOpenWindowsAutomatically = true
    s.mediaPlaybackRequiresUserGesture = false
    s.useWideViewPort = true
    s.loadWithOverviewMode = true
    s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    s.userAgentString = s.userAgentString.replace("; wv", "").replace(Regex("Version/\\d+\\.\\d+\\s"), "")
    val cm = CookieManager.getInstance()
    cm.setAcceptCookie(true)
    cm.setAcceptThirdPartyCookies(w, true)
}

@Composable
actual fun AvenWebView(modifier: Modifier, proxy: String) {
    val holder = remember { arrayOfNulls<WebView>(1) }
    LaunchedEffect(AvenBrowser.cmdNonce) {
        val w = holder[0] ?: return@LaunchedEffect
        when (val c = AvenBrowser.cmd) {
            is AvenCmd.Go -> w.loadUrl(c.url)
            AvenCmd.Back -> if (w.canGoBack()) w.goBack()
            AvenCmd.Forward -> if (w.canGoForward()) w.goForward()
            AvenCmd.Reload -> w.reload()
            AvenCmd.Stop -> w.stopLoading()
            null -> Unit
        }
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            applyProxy(proxy)
            WebView(ctx).apply {
                configureWeb(this)
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        AvenBrowser.error = ""
                        if (url != null) {
                            AvenBrowser.url = url
                            AvenBrowser.input = url
                        }
                    }

                    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                        if (url != null) {
                            AvenBrowser.url = url
                            AvenBrowser.input = url
                        }
                        AvenBrowser.canBack = view?.canGoBack() == true
                        AvenBrowser.canForward = view?.canGoForward() == true
                    }

                    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                        if (request?.isForMainFrame == true) {
                            AvenBrowser.error = error?.description?.toString() ?: "ошибка сети"
                        }
                    }

                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val u = request?.url?.toString() ?: return false
                        if (u.startsWith("http://") || u.startsWith("https://") || u.startsWith("about:")) return false
                        runCatching {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                        return true
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        AvenBrowser.progress = newProgress
                    }
                }
                setDownloadListener { dl, _, _, _, _ ->
                    runCatching {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(dl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
                holder[0] = this
                loadUrl(AvenBrowser.startUrl)
            }
        },
        onRelease = {
            holder[0] = null
            it.destroy()
        },
    )
}
