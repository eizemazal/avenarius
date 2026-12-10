package com.avenarius.app.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import java.lang.reflect.InvocationTargetException

fun ensureBuildFingerprint() = Unit

fun isComposeUiTestSupported(): Boolean {
    val buildClass =
        try {
            Class.forName("android.os.Build")
        } catch (_: ClassNotFoundException) {
            return true
        }

    val hasRobolectric =
        runCatching {
            val fingerprint = buildClass.getField("FINGERPRINT").get(null) as? String
            fingerprint?.lowercase()?.contains("robolectric") == true &&
                Class.forName("org.robolectric.Robolectric") != null
        }.getOrDefault(false)
    if (hasRobolectric) return true

    return runCatching {
        Class
            .forName("androidx.test.platform.app.InstrumentationRegistry")
            .getMethod("getInstrumentation")
            .invoke(null) != null
    }.getOrDefault(false)
}

@OptIn(ExperimentalTestApi::class)
fun runSupportedComposeUiTest(block: ComposeUiTest.() -> Unit) {
    if (!isComposeUiTestSupported()) {
        skipUnsupportedComposeUiTest()
        return
    }
    runComposeUiTest(block = block)
}

private fun skipUnsupportedComposeUiTest() {
    val message =
        "Compose UI tests require Skiko (:composeApp:desktopTest), Robolectric, or Android instrumentation"
    try {
        Class
            .forName("org.junit.Assume")
            .getMethod("assumeTrue", String::class.java, Boolean::class.javaPrimitiveType)
            .invoke(null, message, false)
    } catch (e: InvocationTargetException) {
        throw e.targetException
    }
}
