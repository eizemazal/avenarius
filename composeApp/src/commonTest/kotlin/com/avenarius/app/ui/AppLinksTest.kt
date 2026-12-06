package com.avenarius.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class AppLinksTest {
    @Test
    fun theResetSessionUrlAppendsTheActionToTheBareRecoveryPage() {
        assertEquals(
            "https://go.max.ru/recovery?action=reset-session",
            AppLinks.resetSessionUrl("https://go.max.ru/recovery"),
        )
    }

    @Test
    fun aRecoveryUrlThatAlreadyCarriesParametersGetsAnAmpersand() {
        assertEquals(
            "https://go.max.ru/recovery?x=1&action=reset-session",
            AppLinks.resetSessionUrl("https://go.max.ru/recovery?x=1"),
        )
    }
}
