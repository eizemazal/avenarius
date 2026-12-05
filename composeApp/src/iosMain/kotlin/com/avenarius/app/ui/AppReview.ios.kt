package com.avenarius.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

// iOS: no in-app review prompt for now.
@Composable
actual fun rememberAppReviewLauncher(): () -> Unit = remember<() -> Unit> { {} }
