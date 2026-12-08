package org.eightv.webhid

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HidFilterMatcherTest {

    private val vendorCandidate = HidFilterTarget(
        vendorId = 0x3434, // Keychron
        productId = 0xD030,
        collections = listOf(
            ParsedHidCollection(
                usagePage = 0xFFC1,
                usage = 0x01,
                type = 1,
                inputReports = emptyList(),
                outputReports = emptyList(),
                featureReports = emptyList(),
            )
        ),
    )

    private val bootMouseCandidate = HidFilterTarget(
        vendorId = 0x3434,
        productId = 0xD030,
        collections = listOf(
            ParsedHidCollection(
                usagePage = 0x0001,
                usage = 0x0002,
                type = 1,
                inputReports = emptyList(),
                outputReports = emptyList(),
                featureReports = emptyList(),
            )
        ),
    )

    @Test
    fun matchesVendorFilterAndRejectsBootMouse() {
        val opts = """{"filters":[{"vendorId":13364,"usagePage":65473}]}"""
        assertTrue(HidFilterMatcher.matchesOptions(vendorCandidate, opts))
        assertFalse(HidFilterMatcher.matchesOptions(bootMouseCandidate, opts))
    }

    @Test
    fun respectsExclusionFilters() {
        val opts = """{"filters":[{"vendorId":13364}],"exclusionFilters":[{"usagePage":1,"usage":2}]}"""
        assertTrue(HidFilterMatcher.matchesOptions(vendorCandidate, opts))
        assertFalse(HidFilterMatcher.matchesOptions(bootMouseCandidate, opts))
    }

    @Test
    fun emptyFiltersMatchAll() {
        assertTrue(HidFilterMatcher.matchesOptions(vendorCandidate, "{}"))
        assertTrue(HidFilterMatcher.matchesOptions(bootMouseCandidate, """{"filters":[]}"""))
    }
}
