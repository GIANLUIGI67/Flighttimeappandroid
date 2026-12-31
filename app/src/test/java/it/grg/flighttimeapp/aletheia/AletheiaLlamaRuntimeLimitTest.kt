package it.grg.flighttimeapp.aletheia

import org.junit.Assert.assertEquals
import org.junit.Test

/** 19/12/2026: the stop position must be counted after the prompt, never inside it. */
class AletheiaLlamaRuntimeLimitTest {
    @Test fun promptLongerThanMaxTokensStillGeneratesMaxTokens() {
        // Prompt tokens + requested new tokens; stop position is after the prompt.
        assertEquals(420 + 320, AletheiaLlamaRuntime.generationLimit(420, 320, 2048))
    }
    @Test fun limitNeverPassesTheContextWindow() {
        assertEquals(1024, AletheiaLlamaRuntime.generationLimit(900, 220, 1024))
    }
    @Test fun promptFillingTheContextYieldsNoNewTokens() {
        assertEquals(1100, AletheiaLlamaRuntime.generationLimit(1100, 220, 1024))
    }
    @Test fun maxTokensIsClampedTo16And512() {
        assertEquals(100 + 16, AletheiaLlamaRuntime.generationLimit(100, 5, 2048))
        assertEquals(100 + 512, AletheiaLlamaRuntime.generationLimit(100, 4000, 2048))
    }
    @Test fun powerSaveBudget() {
        assertEquals(
            505 + AletheiaLlamaRuntime.POWER_SAVE_MAX_TOKENS,
            AletheiaLlamaRuntime.generationLimit(505, AletheiaLlamaRuntime.POWER_SAVE_MAX_TOKENS, 1024)
        )
    }
}
