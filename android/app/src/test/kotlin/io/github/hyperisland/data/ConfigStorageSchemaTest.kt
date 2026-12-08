package io.github.hyperisland.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigStorageSchemaTest {
    @Test fun integerJsonNumbersKeepThePreferenceType() {
        val restored = 1
        assertTrue(ConfigStorageSchema.isDouble("pref_ai_temperature", restored))
        assertTrue(ConfigStorageSchema.isDouble("pref_island_height", 42L))
        assertFalse(ConfigStorageSchema.isDouble("pref_default_status_bar_icon", restored))
        assertEquals(1.0, ConfigStorageSchema.decodeDouble(ConfigStorageSchema.encodeDouble(restored)))
    }

    @Test fun oldChannelFieldsKeepTheirOverrides() {
        val fields = ConfigStorageSchema.channelFields
        assertEquals("pref_channel_status_bar_icon_", fields.getValue("status_bar_icon").prefix)
        assertEquals("default", fields.getValue("timeout").defaultValue)
        assertEquals("generic_progress", ConfigStorageSchema.channelTemplate("download_lite"))
        assertEquals("notification_island", ConfigStorageSchema.channelTemplate("notification_island"))
    }
}
