package io.github.devjardins.sidespeed.companion.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AddTvScreenTest {
    private val typed = "10.0.2.15:5555"

    @Test fun typedAddressShowsItsOwnFailure() {
        // A failed typed add is filed under its address; it used to show nowhere.
        val state = CompanionUiState(error = Copy.BAD_ADDRESS, addErrors = mapOf(typed to Copy.BAD_ADDRESS))
        assertEquals(Copy.BAD_ADDRESS, typedAddError(state, " $typed "))
    }

    @Test fun foundTvFailureStaysUnderThatTv() {
        val state = CompanionUiState(error = Copy.NOT_TRUSTED_ADD, addErrors = mapOf("192.168.1.9" to Copy.NOT_TRUSTED_ADD))
        assertNull(typedAddError(state, "192.168.1.50"))
    }

    @Test fun generalErrorShowsWhenNoAddFailed() {
        val state = CompanionUiState(error = Copy.BAD_ADDRESS)
        assertEquals(Copy.BAD_ADDRESS, typedAddError(state, ""))
    }
}
