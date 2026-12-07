package io.github.hyperisland.pet

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PetIslandIdentityTest {
    @Test
    fun fixedWidthRuleMatchesOnlyTheSeparatePetNotification() {
        assertTrue(isSeparatePetIslandKey("0|com.android.systemui|$PET_ISLAND_NOTIFICATION_ID|null|1000"))
        assertFalse(isSeparatePetIslandKey("0|com.android.systemui|${0x4B494B49}|null|1000"))
        assertFalse(isSeparatePetIslandKey("0|io.github.hyperisland|$PET_ISLAND_NOTIFICATION_ID|null|1000"))
        assertFalse(isSeparatePetIslandKey(PET_ISLAND_NOTIFICATION_ID.toString()))
    }
}
