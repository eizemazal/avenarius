package com.avenarius.app

import androidx.compose.ui.window.ComposeUIViewController
import com.avenarius.app.data.IosStorage
import com.avenarius.app.data.Prefs
import com.avenarius.app.net.MaxClient
import com.avenarius.app.ui.App
import com.avenarius.app.ui.AppViewModel
import platform.UIKit.UIViewController

// Один на процесс: как на десктопе, ViewModel создаётся напрямую, без фабрики.
private val viewModel: AppViewModel by lazy { AppViewModel(Prefs(IosStorage()), MaxClient()) }

/** Точка входа для iOS: Swift-обёртка показывает этот контроллер. */
fun MainViewController(): UIViewController = ComposeUIViewController { App(viewModel) }
