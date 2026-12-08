package org.eightv.webhid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HidDescriptorParserTest {

    @Test
    fun parsesBootMouseDescriptorWithoutReportIds() {
        // Standard HID Boot Mouse: Usage Page (Generic Desktop 0x01), Usage (Mouse 0x02), Collection (Application)
        val raw = byteArrayOf(
            0x05, 0x01,       // Usage Page (Generic Desktop)
            0x09, 0x02,       // Usage (Mouse)
            0xA1.toByte(), 0x01, // Collection (Application)
            0x75, 0x08,       // Report Size (8)
            0x95.toByte(), 0x03, // Report Count (3)
            0x81.toByte(), 0x02, // Input (Data, Var, Abs)
            0xC0.toByte(),    // End Collection
        )

        val parsed = HidDescriptorParser.parse(raw)
        assertFalse(parsed.usesReportIds)
        assertEquals(1, parsed.collections.size)
        val col = parsed.collections[0]
        assertEquals(0x0001, col.usagePage)
        assertEquals(0x0002, col.usage)
        assertEquals(1, col.inputReports.size)
        assertEquals(0, col.inputReports[0].reportId)
        assertEquals(8, col.inputReports[0].reportSize)
        assertEquals(3, col.inputReports[0].reportCount)
    }

    @Test
    fun parsesVendorQmkViaDescriptorWithReportSizes() {
        // Keychron / QMK VIA raw HID: Usage Page (0xFF60), Usage (0x61), 32-byte Input/Output
        val raw = byteArrayOf(
            0x06, 0x60, 0xFF.toByte(), // Usage Page (0xFF60)
            0x09, 0x61,                // Usage (0x61)
            0xA1.toByte(), 0x01,       // Collection (Application)
            0x75, 0x08,                // Report Size (8)
            0x95.toByte(), 0x20,       // Report Count (32)
            0x81.toByte(), 0x02,       // Input
            0x91.toByte(), 0x02,       // Output
            0xC0.toByte(),             // End Collection
        )

        val parsed = HidDescriptorParser.parse(raw)
        assertFalse(parsed.usesReportIds)
        assertEquals(1, parsed.collections.size)
        val col = parsed.collections[0]
        assertEquals(0xFF60, col.usagePage)
        assertEquals(0x0061, col.usage)
        assertEquals(1, col.inputReports.size)
        assertEquals(1, col.outputReports.size)
        assertEquals(32, col.inputReports[0].reportCount)
    }

    @Test
    fun preservesGlobalStateAcrossPushPopAndReportIds() {
        val raw = byteArrayOf(
            0x06, 0xC1.toByte(), 0xFF.toByte(), // Usage Page (0xFFC1)
            0x09, 0x01,                         // Usage (0x01)
            0xA1.toByte(), 0x01,                // Collection (Application)
            0x85.toByte(), 0x05,                // Report ID (5)
            0xA4.toByte(),                      // PUSH
            0x05, 0x09,                         // Usage Page (Button 0x09)
            0x85.toByte(), 0x09,                // Report ID (9)
            0xB4.toByte(),                      // POP (restores UsagePage 0xFFC1, ReportID 5)
            0x75, 0x08,                         // Report Size (8)
            0x95.toByte(), 0x40,                // Report Count (64)
            0xB1.toByte(), 0x02,                // Feature (64 bytes, Report ID 5)
            0xC0.toByte(),                      // End Collection
        )

        val parsed = HidDescriptorParser.parse(raw)
        assertTrue(parsed.usesReportIds)
        assertEquals(1, parsed.collections.size)
        val col = parsed.collections[0]
        assertEquals(0xFFC1, col.usagePage)
        assertEquals(1, col.featureReports.size)
        assertEquals(5, col.featureReports[0].reportId)
        assertEquals(64, col.featureReports[0].reportCount)
        assertEquals(64, parsed.maxFeatureReportBytes)
    }

    @Test
    fun parsesExtendedFourByteUsageAndLongItem() {
        val raw = byteArrayOf(
            0xFE.toByte(), 0x02, 0x00, 0x11, 0x22, // Long item (2 data bytes)
            0x0B, 0x34, 0x12, 0xC2.toByte(), 0xFF.toByte(), // 4-byte Usage: page=0xFFC2, usage=0x1234
            0xA1.toByte(), 0x01, // Collection (Application)
            0xC0.toByte(),       // End Collection
        )

        val parsed = HidDescriptorParser.parse(raw)
        assertEquals(1, parsed.collections.size)
        assertEquals(0xFFC2, parsed.collections[0].usagePage)
        assertEquals(0x1234, parsed.collections[0].usage)
    }
}
