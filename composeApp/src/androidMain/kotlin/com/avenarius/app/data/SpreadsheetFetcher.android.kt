package com.avenarius.app.data

import android.accounts.Account
import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.avenarius.app.Session
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

private const val TAG = "SpreadsheetGoogleAuth"
internal const val GOOGLE_ACCOUNT_TYPE = "com.google"
private const val OAUTH_SPREADSHEETS_SCOPE = "oauth2:https://www.googleapis.com/auth/spreadsheets.readonly"
private const val OAUTH_DRIVE_SCOPE = "oauth2:https://www.googleapis.com/auth/drive.readonly"

private val WEBVIEW_VERSION_REGEX = Regex("""Version/\d+\.\d+\s*""")
private val GOOGLE_SHEET_ID_FROM_EXPORT_REGEX = Regex("""/spreadsheets/d/([a-zA-Z0-9_-]+)""")

@Volatile
private var cachedBrowserUserAgent: String? = null

internal fun spreadsheetBrowserUserAgent(): String {
    cachedBrowserUserAgent?.let { return it }
    val ctx = Session.appContextOrNull ?: return FALLBACK_CHROME_UA
    val resolved =
        runCatching { WebSettings.getDefaultUserAgent(ctx) }
            .getOrNull()
            ?.replace("; wv", "")
            ?.replace(WEBVIEW_VERSION_REGEX, "")
            ?.takeIf { it.isNotBlank() }
            ?: FALLBACK_CHROME_UA
    cachedBrowserUserAgent = resolved
    return resolved
}

private const val FALLBACK_CHROME_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

internal sealed interface SystemGoogleAuthResult {
    data class WebLoginUrl(
        val url: String,
    ) : SystemGoogleAuthResult

    data class OAuthBearerToken(
        val token: String,
    ) : SystemGoogleAuthResult

    data class Unavailable(
        val reason: String,
    ) : SystemGoogleAuthResult
}

internal object SpreadsheetGoogleAccountAuth {
    @Volatile
    var selectedAccountName: String? = null

    @Volatile
    var bearerToken: String? = null

    fun findVisibleSystemAccount(context: Context): Account? {
        val accounts =
            runCatching {
                AccountManager.get(context).getAccountsByType(GOOGLE_ACCOUNT_TYPE)
            }.getOrNull().orEmpty()
        if (accounts.isEmpty()) return null
        val preferred = selectedAccountName
        return accounts.firstOrNull { !preferred.isNullOrBlank() && it.name == preferred }
            ?: accounts.first()
    }

    fun invalidateCurrentBearerToken(context: Context) {
        val token = bearerToken ?: return
        bearerToken = null
        runCatching {
            AccountManager.get(context).invalidateAuthToken(GOOGLE_ACCOUNT_TYPE, token)
        }
    }

    fun requestAuth(
        context: Context,
        account: Account,
        targetUrl: String,
    ): SystemGoogleAuthResult {
        selectedAccountName = account.name
        val accountManager = AccountManager.get(context)
        val encodedTarget = Uri.encode(targetUrl.ifBlank { "https://docs.google.com/" })
        val tokenTypes =
            listOf(
                "weblogin:service=wise&continue=$encodedTarget",
                "weblogin:continue=$encodedTarget",
                OAUTH_SPREADSHEETS_SCOPE,
                OAUTH_DRIVE_SCOPE,
            )

        var lastReason = "unavailable"
        for (tokenType in tokenTypes) {
            val isWebLogin = tokenType.startsWith("weblogin:")
            try {
                // Silent check only: launching AccountManager's KEY_INTENT for `weblogin:` on a
                // non-Google-signed app displays GMS's broken "UnsupportedTokenLabel" screen and fails.
                val bundle = accountManager.getAuthToken(account, tokenType, null, false, null, null).result
                val token = bundle?.getString(AccountManager.KEY_AUTHTOKEN)
                if (!token.isNullOrBlank()) {
                    if (isWebLogin && (token.startsWith("https://") || token.startsWith("http://"))) {
                        Log.i(TAG, "system_auth=weblogin_url_ok")
                        return SystemGoogleAuthResult.WebLoginUrl(token)
                    } else if (!isWebLogin) {
                        bearerToken = token
                        Log.i(TAG, "system_auth=oauth_bearer_ok")
                        return SystemGoogleAuthResult.OAuthBearerToken(token)
                    }
                }
                lastReason = "consent_skipped"
            } catch (e: Throwable) {
                lastReason = e::class.java.simpleName
                Log.w(
                    TAG,
                    "system_auth_attempt_failed type=${if (isWebLogin) "weblogin" else "oauth2"} err=$lastReason",
                )
            }
        }
        return SystemGoogleAuthResult.Unavailable(lastReason)
    }

    fun hasGoogleSessionCookies(): Boolean {
        val cookieManager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return false
        val docsCookies = runCatching { cookieManager.getCookie("https://docs.google.com").orEmpty() }.getOrDefault("")
        val googleCookies =
            runCatching { cookieManager.getCookie("https://accounts.google.com").orEmpty() }.getOrDefault("")
        val combined = "$docsCookies; $googleCookies"
        return combined.contains("SID=") ||
            combined.contains("OSID=") ||
            combined.contains("__Secure-1PSID=") ||
            combined.contains("__Secure-3PSID=") ||
            combined.contains("SAPISID=") ||
            combined.contains("LSID=")
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun establishCookiesFromWebLoginUrl(
        context: Context,
        webLoginUrl: String,
    ): Boolean =
        withContext(Dispatchers.Main) {
            val done = CompletableDeferred<Boolean>()
            val webView = WebView(context)
            try {
                val cookieManager = configureSpreadsheetGoogleWebView(webView)
                webView.webViewClient =
                    object : WebViewClient() {
                        override fun onPageFinished(
                            view: WebView?,
                            url: String?,
                        ) {
                            runCatching { cookieManager.flush() }
                            val onDocs = isAuthenticatedGoogleDocsUrl(url.orEmpty())
                            if (hasGoogleSessionCookies() && onDocs && !done.isCompleted) {
                                done.complete(true)
                            }
                        }
                    }
                webView.loadUrl(webLoginUrl)
                withTimeoutOrNull(12_000L) { done.await() } ?: hasGoogleSessionCookies()
            } finally {
                runCatching { CookieManager.getInstance().flush() }
                runCatching { webView.destroy() }
            }
        }

    suspend fun trySilentRefresh(
        context: Context,
        targetUrl: String,
    ): Boolean {
        val account = findVisibleSystemAccount(context) ?: return false
        return when (val res = withContext(Dispatchers.IO) { requestAuth(context, account, targetUrl) }) {
            is SystemGoogleAuthResult.WebLoginUrl -> establishCookiesFromWebLoginUrl(context, res.url)
            is SystemGoogleAuthResult.OAuthBearerToken -> res.token.isNotBlank()
            is SystemGoogleAuthResult.Unavailable -> false
        }
    }
}

private fun isGoogleSpreadsheetHost(host: String): Boolean =
    host.equals("docs.google.com", ignoreCase = true) ||
        host.endsWith(".google.com", ignoreCase = true) ||
        host.endsWith(".googleapis.com", ignoreCase = true) ||
        host.endsWith(".googleusercontent.com", ignoreCase = true)

private val spreadsheetHttpClient: OkHttpClient by lazy {
    OkHttpClient
        .Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val urlStr = request.url.toString()
            val host = request.url.host
            val cookieMgr = runCatching { CookieManager.getInstance() }.getOrNull()
            val cookie = runCatching { cookieMgr?.getCookie(urlStr) }.getOrNull()
            val bearer = SpreadsheetGoogleAccountAuth.bearerToken
            val updatedReq =
                request
                    .newBuilder()
                    .header("User-Agent", spreadsheetBrowserUserAgent())
                    .apply {
                        if (!cookie.isNullOrBlank()) {
                            header("Cookie", cookie)
                        }
                        if (!bearer.isNullOrBlank() &&
                            isGoogleSpreadsheetHost(host) &&
                            request.header("Authorization") == null
                        ) {
                            header("Authorization", "Bearer $bearer")
                        }
                    }.build()
            val response = chain.proceed(updatedReq)
            if (cookieMgr != null) {
                for (setCookie in response.headers("Set-Cookie")) {
                    runCatching { cookieMgr.setCookie(urlStr, setCookie) }
                }
            }
            response
        }.build()
}

private const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
private const val GOOGLE_SHEET_DOC_MIME = "application/vnd.google-apps.spreadsheet"

private fun isPdfHeader(bytes: ByteArray): Boolean =
    bytes.size >= 5 &&
        bytes[0] == '%'.code.toByte() &&
        bytes[1] == 'P'.code.toByte() &&
        bytes[2] == 'D'.code.toByte() &&
        bytes[3] == 'F'.code.toByte() &&
        bytes[4] == '-'.code.toByte()

internal fun readSpreadsheetContentUri(
    context: Context,
    uri: Uri,
): ByteArray? {
    val resolver = context.contentResolver
    val directMime = runCatching { resolver.getType(uri).orEmpty() }.getOrDefault("")
    val streamTypes = runCatching { resolver.getStreamTypes(uri, "*/*").orEmpty().toSet() }.getOrDefault(emptySet())
    val preferTypedExport =
        directMime.equals(GOOGLE_SHEET_DOC_MIME, ignoreCase = true) ||
            XLSX_MIME in streamTypes

    fun tryTypedExport(): ByteArray? {
        for (exportMime in listOf(XLSX_MIME, "text/csv")) {
            val exported =
                runCatching {
                    resolver.openTypedAssetFileDescriptor(uri, exportMime, null)?.use { afd ->
                        afd.createInputStream().use { readBoundedSpreadsheetBytes(it) }
                    }
                }.getOrNull()
            if (exported != null && exported.isNotEmpty() && !isPdfHeader(exported)) {
                return exported
            }
        }
        return null
    }

    fun tryDirectStream(): ByteArray? {
        val raw =
            runCatching {
                resolver.openInputStream(uri)?.use { readBoundedSpreadsheetBytes(it) }
            }.getOrNull()
        return raw?.takeIf { it.isNotEmpty() && !isPdfHeader(it) }
    }

    return if (preferTypedExport) {
        tryTypedExport() ?: tryDirectStream()
    } else {
        tryDirectStream() ?: tryTypedExport()
    }
}

@SuppressLint("SetJavaScriptEnabled")
internal fun configureSpreadsheetGoogleWebView(webView: WebView): CookieManager =
    CookieManager.getInstance().also { cookieManager ->
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.javaScriptCanOpenWindowsAutomatically = true
        webView.settings.userAgentString = spreadsheetBrowserUserAgent()
    }

internal fun buildGoogleAccountChooserUrl(
    email: String,
    continueUrl: String,
): String =
    "https://accounts.google.com/AccountChooser" +
        "?Email=${Uri.encode(email)}" +
        "&continue=${Uri.encode(continueUrl)}"

private fun executeSpreadsheetHttpDownload(url: String): ByteArray {
    val request =
        Request
            .Builder()
            .url(url)
            .get()
            .build()
    spreadsheetHttpClient.newCall(request).execute().use { response ->
        val body = response.body
        return body?.byteStream().use { stream ->
            readValidatedSpreadsheetHttpResponse(
                requestUrl = url,
                statusCode = response.code,
                finalHost = response.request.url.host,
                contentType = response.header("Content-Type"),
                contentLength = body?.contentLength() ?: -1L,
                bodyStream = stream,
            )
        }
    }
}

private fun tryDriveApiExportIfBearerPresent(url: String): ByteArray? {
    val bearer = SpreadsheetGoogleAccountAuth.bearerToken ?: return null
    if (bearer.isBlank() || !url.contains("format=xlsx")) return null
    val sheetId = GOOGLE_SHEET_ID_FROM_EXPORT_REGEX.find(url)?.groupValues?.getOrNull(1) ?: return null
    val driveExportUrl =
        "https://www.googleapis.com/drive/v3/files/$sheetId/export?mimeType=${Uri.encode(XLSX_MIME)}"
    return runCatching { executeSpreadsheetHttpDownload(driveExportUrl) }.getOrNull()
}

actual val PlatformSpreadsheetFetcher: SpreadsheetFetcher =
    SpreadsheetFetcher { url ->
        withContext(Dispatchers.IO) {
            when {
                url.startsWith("content://", ignoreCase = true) -> {
                    val ctx =
                        Session.appContextOrNull
                            ?: throw IllegalStateException("Контекст Android недоступен")
                    readSpreadsheetContentUri(ctx, Uri.parse(url))
                        ?: throw IllegalStateException("Не удалось прочитать выбранный файл")
                }
                url.startsWith("file:", ignoreCase = true) -> {
                    val path = Uri.parse(url).path ?: throw IllegalArgumentException("Некорректный путь к файлу")
                    File(path).inputStream().use { readBoundedSpreadsheetBytes(it) }
                }
                else -> {
                    try {
                        executeSpreadsheetHttpDownload(url)
                    } catch (authErr: SpreadsheetAuthRequiredException) {
                        tryDriveApiExportIfBearerPresent(url)?.let { return@withContext it }
                        val ctx = Session.appContextOrNull ?: throw authErr
                        SpreadsheetGoogleAccountAuth.invalidateCurrentBearerToken(ctx)
                        if (!SpreadsheetGoogleAccountAuth.trySilentRefresh(ctx, url)) {
                            throw authErr
                        }
                        try {
                            executeSpreadsheetHttpDownload(url)
                        } catch (_: SpreadsheetAuthRequiredException) {
                            tryDriveApiExportIfBearerPresent(url) ?: throw authErr
                        }
                    }
                }
            }
        }
    }
