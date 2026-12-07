package io.github.hyperisland.compose.page.settings

import io.github.hyperisland.compose.data.ConfigPreset
import io.github.hyperisland.compose.service.HubException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetCloudStateTest {
    @Test
    fun failedInitialLoadCanRetryAndAcceptAnEmptyList() = runBlocking {
        var calls = 0
        val state = PresetCloudState {
            if (++calls == 1) throw HubException(503, "Unavailable", null)
            emptyList()
        }

        state.ensureLoaded()
        assertFalse(state.loaded)
        assertTrue(state.initialLoadFailed)

        assertTrue(state.refresh())
        state.ensureLoaded()

        assertTrue(state.loaded)
        assertFalse(state.initialLoadFailed)
        assertEquals(2, calls)
    }

    @Test
    fun failedRefreshKeepsThePreviousCompleteList() = runBlocking {
        val previous = listOf(
            ConfigPreset(
                id = "hub:1",
                title = "Preset",
                content = "",
                author = "",
                downloads = 0L,
                local = false,
                sections = emptyMap(),
            ),
        )
        var fail = false
        val state = PresetCloudState {
            if (fail) throw HubException(503, "Unavailable", null)
            previous
        }

        state.ensureLoaded()
        fail = true

        assertFalse(state.refresh())
        assertEquals(previous, state.presets)
        assertTrue(state.loaded)
        assertFalse(state.initialLoadFailed)
        assertFalse(state.refreshing)
    }

    @Test
    fun cancelledLoadLeavesTheListEligibleForRetry() = runBlocking {
        val state = PresetCloudState { throw CancellationException() }

        val failure = runCatching { state.ensureLoaded() }.exceptionOrNull()

        assertTrue(failure is CancellationException)
        assertFalse(state.loaded)
        assertFalse(state.initialLoadFailed)
        assertFalse(state.refreshing)
    }
}
