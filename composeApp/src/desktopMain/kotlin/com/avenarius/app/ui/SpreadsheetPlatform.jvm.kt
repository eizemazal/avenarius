package com.avenarius.app.ui

import androidx.compose.runtime.Composable

actual val spreadsheetGoogleAuthSupported: Boolean = false

actual val spreadsheetFileImportSupported: Boolean = false

@Composable
actual fun SpreadsheetGoogleAuthDialog(
    spreadsheetUrl: String,
    onAuthenticated: () -> Unit,
    onImportFile: ((fileName: String, bytes: ByteArray, persistentUri: String?) -> Unit)?,
    onDismiss: () -> Unit,
) = Unit

@Composable
actual fun rememberSpreadsheetFileImporter(onImported: (fileName: String, bytes: ByteArray, persistentUri: String?) -> Unit): () -> Unit =
    {}
