package com.avenarius.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable

/** На iOS нет Material You. */
@Composable
internal actual fun dynamicColorScheme(dark: Boolean): ColorScheme? = null
