package org.eightv.webhid

import org.json.JSONArray
import org.json.JSONObject

data class HidFilterTarget(
    val vendorId: Int,
    val productId: Int,
    val collections: List<ParsedHidCollection>,
)

/**
 * Pure Kotlin implementation of W3C WebHID `filters` and `exclusionFilters` matching.
 */
object HidFilterMatcher {
    fun matchesOptions(target: HidFilterTarget, optionsJson: String): Boolean {
        val obj = runCatching { JSONObject(optionsJson) }.getOrNull() ?: return true
        val filters = obj.optJSONArray("filters")
        val exclusionFilters = obj.optJSONArray("exclusionFilters")

        val included = if (filters == null || filters.length() == 0) {
            true
        } else {
            matchesAnyFilter(target, filters)
        }

        if (!included) return false

        if (exclusionFilters != null && exclusionFilters.length() > 0) {
            if (matchesAnyFilter(target, exclusionFilters)) return false
        }

        return true
    }

    private fun matchesAnyFilter(target: HidFilterTarget, filters: JSONArray): Boolean {
        for (idx in 0 until filters.length()) {
            val f = filters.optJSONObject(idx) ?: continue
            val vidOk = !f.has("vendorId") || f.getInt("vendorId") == target.vendorId
            val pidOk = !f.has("productId") || f.getInt("productId") == target.productId
            val pageOk = !f.has("usagePage") || target.collections.any { it.usagePage == f.getInt("usagePage") }
            val usageOk = !f.has("usage") || target.collections.any { it.usage == f.getInt("usage") }
            if (vidOk && pidOk && pageOk && usageOk) return true
        }
        return false
    }
}
