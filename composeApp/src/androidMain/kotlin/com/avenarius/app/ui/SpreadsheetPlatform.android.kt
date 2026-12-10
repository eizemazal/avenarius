package com.avenarius.app.ui

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import com.avenarius.app.data.GOOGLE_ACCOUNT_TYPE
import com.avenarius.app.data.SpreadsheetGoogleAccountAuth
import com.avenarius.app.data.SystemGoogleAuthResult
import com.avenarius.app.data.buildGoogleAccountChooserUrl
import com.avenarius.app.data.configureSpreadsheetGoogleWebView
import com.avenarius.app.data.isAuthenticatedGoogleDocsUrl
import com.avenarius.app.data.readSpreadsheetContentUri
import com.avenarius.app.ui.theme.Radius
import com.avenarius.app.ui.theme.Spacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

actual val spreadsheetGoogleAuthSupported: Boolean = true

actual val spreadsheetFileImportSupported: Boolean = true

@Composable
actual fun SpreadsheetGoogleAuthDialog(
    spreadsheetUrl: String,
    onAuthenticated: () -> Unit,
    onImportFile: ((fileName: String, bytes: ByteArray, persistentUri: String?) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestOnAuthenticated by rememberUpdatedState(onAuthenticated)
    val latestOnImportFile by rememberUpdatedState(onImportFile)
    val targetSheetUrl = spreadsheetUrl.ifBlank { "https://docs.google.com/" }

    var progress by remember { mutableIntStateOf(0) }
    var currentHost by remember { mutableStateOf("accounts.google.com") }
    var autoCompleted by remember { mutableStateOf(false) }
    var resolvingSystemAuth by remember { mutableStateOf(true) }
    var systemPickerCanceled by remember { mutableStateOf(false) }
    var systemDirectTokenUnavailable by remember { mutableStateOf(false) }
    var webViewTargetUrl by remember { mutableStateOf<String?>(null) }
    var webViewInstance by remember { mutableStateOf<WebView?>(null) }

    val drivePicker =
        rememberSpreadsheetDocumentLauncher(
            mimeTypes =
                arrayOf(
                    "application/vnd.google-apps.spreadsheet",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "text/csv",
                ),
            onImported = { fileName, bytes, persistentUri ->
                latestOnImportFile?.invoke(fileName, bytes, persistentUri)
            },
        )

    fun loadUrlInWebView(url: String) {
        resolvingSystemAuth = false
        systemPickerCanceled = false
        webViewTargetUrl = url
        webViewInstance?.loadUrl(url)
    }

    fun authenticateSelectedAccount(account: Account) {
        resolvingSystemAuth = true
        systemPickerCanceled = false
        currentHost = account.name
        scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    SpreadsheetGoogleAccountAuth.requestAuth(
                        context = context,
                        account = account,
                        targetUrl = targetSheetUrl,
                    )
                }
            when (result) {
                is SystemGoogleAuthResult.WebLoginUrl -> {
                    systemDirectTokenUnavailable = false
                    loadUrlInWebView(result.url)
                }
                is SystemGoogleAuthResult.OAuthBearerToken -> {
                    resolvingSystemAuth = false
                    if (!autoCompleted) {
                        autoCompleted = true
                        latestOnAuthenticated()
                    }
                }
                is SystemGoogleAuthResult.Unavailable -> {
                    systemDirectTokenUnavailable = true
                    loadUrlInWebView(buildGoogleAccountChooserUrl(account.name, targetSheetUrl))
                }
            }
        }
    }

    val accountPickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            val data = res.data
            val accountName = data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
            val accountType = data?.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE) ?: GOOGLE_ACCOUNT_TYPE
            if (res.resultCode == Activity.RESULT_OK && !accountName.isNullOrBlank()) {
                authenticateSelectedAccount(Account(accountName, accountType))
            } else {
                resolvingSystemAuth = false
                if (webViewTargetUrl == null) {
                    systemDirectTokenUnavailable = true
                    loadUrlInWebView(targetSheetUrl)
                }
            }
        }

    fun launchSystemAccountPicker() {
        val existing = SpreadsheetGoogleAccountAuth.findVisibleSystemAccount(context)
        val pickerIntent =
            runCatching {
                @Suppress("DEPRECATION")
                AccountManager.newChooseAccountIntent(
                    existing,
                    null,
                    arrayOf(GOOGLE_ACCOUNT_TYPE),
                    null,
                    null,
                    null,
                    null,
                )
            }.getOrNull()
        if (pickerIntent != null) {
            resolvingSystemAuth = true
            systemPickerCanceled = false
            accountPickerLauncher.launch(pickerIntent)
        } else {
            systemDirectTokenUnavailable = true
            loadUrlInWebView(targetSheetUrl)
        }
    }

    LaunchedEffect(Unit) {
        val existing = SpreadsheetGoogleAccountAuth.findVisibleSystemAccount(context)
        if (existing != null) {
            authenticateSelectedAccount(existing)
        } else {
            systemDirectTokenUnavailable = true
            loadUrlInWebView(targetSheetUrl)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = cs.background,
        ) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Surface(color = cs.surfaceContainer) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .padding(horizontal = Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(AppIcons.Close, contentDescription = "Закрыть")
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Доступ к Google Таблице",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                currentHost,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { launchSystemAccountPicker() }) {
                            Text("Аккаунт")
                        }
                        if (webViewTargetUrl != null) {
                            TextButton(
                                onClick = {
                                    runCatching { CookieManager.getInstance().flush() }
                                    latestOnAuthenticated()
                                },
                            ) {
                                Text("Готово")
                            }
                        }
                    }
                }

                if (systemDirectTokenUnavailable && latestOnImportFile != null) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(cs.secondaryContainer)
                            .padding(horizontal = Spacing.m, vertical = Spacing.s),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        Text(
                            "Системный аккаунт подставлен ниже. Чтобы не вводить пароль в WebView, " +
                                "можно подключить таблицу напрямую через установленный Google Диск:",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSecondaryContainer,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            FilledTonalButton(onClick = drivePicker) {
                                Text("Открыть через Google Диск")
                            }
                            TextButton(onClick = { launchSystemAccountPicker() }) {
                                Text("Сменить аккаунт")
                            }
                        }
                    }
                }

                when {
                    resolvingSystemAuth -> {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(Spacing.xl),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(Spacing.m),
                            ) {
                                CircularProgressIndicator(Modifier.size(36.dp))
                                Text(
                                    "Подключение системного аккаунта Google…",
                                    style = MaterialTheme.typography.bodyLarge,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                    systemPickerCanceled && webViewTargetUrl == null -> {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(Spacing.xl),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(Radius.medium))
                                    .background(cs.surfaceContainer)
                                    .padding(Spacing.l),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(Spacing.m),
                            ) {
                                Text(
                                    "Выберите способ подключения",
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    "Используйте системный аккаунт Google на устройстве или подключите " +
                                        "таблицу через приложение Google Диск без ввода пароля.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                                Button(
                                    onClick = { launchSystemAccountPicker() },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Системный аккаунт Google")
                                }
                                if (latestOnImportFile != null) {
                                    FilledTonalButton(
                                        onClick = drivePicker,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text("Подключить через Google Диск")
                                    }
                                }
                                OutlinedButton(
                                    onClick = { loadUrlInWebView(targetSheetUrl) },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Войти вручную в браузере")
                                }
                            }
                        }
                    }
                    webViewTargetUrl != null -> {
                        val initialUrl = webViewTargetUrl.orEmpty()
                        if (progress in 1..99) {
                            LinearProgressIndicator(
                                progress = { progress / 100f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            Spacer(Modifier.height(2.dp))
                        }
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            onRelease = { view ->
                                webViewInstance = null
                                runCatching { CookieManager.getInstance().flush() }
                                view.destroy()
                            },
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    webViewInstance = this
                                    layoutParams =
                                        ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                        )
                                    val cookieManager = configureSpreadsheetGoogleWebView(this)
                                    webChromeClient =
                                        object : WebChromeClient() {
                                            override fun onProgressChanged(
                                                view: WebView?,
                                                newProgress: Int,
                                            ) {
                                                progress = newProgress
                                            }
                                        }
                                    webViewClient =
                                        object : WebViewClient() {
                                            override fun onPageStarted(
                                                view: WebView?,
                                                url: String?,
                                                favicon: Bitmap?,
                                            ) {
                                                url?.let { runCatching { it.toUri().host }.getOrNull() }?.let {
                                                    currentHost = it
                                                }
                                            }

                                            override fun onPageFinished(
                                                view: WebView?,
                                                url: String?,
                                            ) {
                                                runCatching { cookieManager.flush() }
                                                val loaded = url.orEmpty()
                                                val host = runCatching { loaded.toUri().host.orEmpty() }.getOrDefault("")
                                                if (host.isNotBlank()) currentHost = host
                                                val hasGoogleSession = SpreadsheetGoogleAccountAuth.hasGoogleSessionCookies()
                                                val onSheetPage =
                                                    host.equals("docs.google.com", ignoreCase = true) &&
                                                        isAuthenticatedGoogleDocsUrl(loaded, requireSpreadsheetPath = true)
                                                if (!autoCompleted && hasGoogleSession && onSheetPage) {
                                                    autoCompleted = true
                                                    latestOnAuthenticated()
                                                }
                                            }
                                        }
                                    loadUrl(initialUrl)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
actual fun rememberSpreadsheetFileImporter(onImported: (fileName: String, bytes: ByteArray, persistentUri: String?) -> Unit): () -> Unit =
    rememberSpreadsheetDocumentLauncher(
        mimeTypes =
            arrayOf(
                "application/vnd.google-apps.spreadsheet",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "text/csv",
                "text/comma-separated-values",
                "text/tab-separated-values",
                "*/*",
            ),
        onImported = onImported,
    )

@Composable
private fun rememberSpreadsheetDocumentLauncher(
    mimeTypes: Array<String>,
    onImported: (fileName: String, bytes: ByteArray, persistentUri: String?) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestCallback by rememberUpdatedState(onImported)
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    val result =
                        withContext(Dispatchers.IO) {
                            val persisted =
                                runCatching {
                                    context.contentResolver.takePersistableUriPermission(
                                        uri,
                                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                                    )
                                    uri.toString()
                                }.getOrNull()
                            val name = queryDisplayName(context.contentResolver, uri) ?: "table.xlsx"
                            val bytes = readSpreadsheetContentUri(context, uri)
                            if (bytes != null && bytes.isNotEmpty()) Triple(name, bytes, persisted) else null
                        }
                    if (result != null) {
                        latestCallback(result.first, result.second, result.third)
                    }
                }
            }
        }
    return { launcher.launch(mimeTypes) }
}
