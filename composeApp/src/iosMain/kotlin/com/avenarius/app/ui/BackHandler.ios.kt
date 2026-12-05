package com.avenarius.app.ui

import androidx.compose.runtime.Composable

// iOS has no system back button; navigation goes through the on-screen back arrows.
@Composable
actual fun PlatformBackHandler(
    enabled: Boolean,
    onBack: () -> Unit,
) {
}
