package com.avenarius.app.ui

import androidx.compose.runtime.Composable

/** True on platforms where an in-app Google sign-in WebView is supported (Android). */
expect val spreadsheetGoogleAuthSupported: Boolean

/** Opens an interactive Google sign-in sheet so restricted Google Spreadsheets can be read. */
@Composable
expect fun SpreadsheetGoogleAuthDialog(
    spreadsheetUrl: String,
    onAuthenticated: () -> Unit,
    onImportFile: ((fileName: String, bytes: ByteArray, persistentUri: String?) -> Unit)? = null,
    onDismiss: () -> Unit,
)

/** True on platforms where importing a local/Drive `.xlsx` or `.csv` file is supported. */
expect val spreadsheetFileImportSupported: Boolean

/** Launches a file picker for `.xlsx` / `.csv` spreadsheets and delivers raw bytes (or persistent URI). */
@Composable
expect fun rememberSpreadsheetFileImporter(onImported: (fileName: String, bytes: ByteArray, persistentUri: String?) -> Unit): () -> Unit
