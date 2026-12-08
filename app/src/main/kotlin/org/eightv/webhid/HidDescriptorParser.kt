package org.eightv.webhid

import org.json.JSONArray
import org.json.JSONObject

data class HidReportItemInfo(
    val reportId: Int,
    val reportSize: Int,
    val reportCount: Int,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("reportId", reportId)
        put(
            "items",
            JSONArray().apply {
                if (reportSize > 0 || reportCount > 0) {
                    put(
                        JSONObject().apply {
                            put("reportSize", reportSize)
                            put("reportCount", reportCount)
                            put("isAbsolute", true)
                        }
                    )
                }
            }
        )
    }
}

data class ParsedHidCollection(
    val usagePage: Int,
    val usage: Int,
    val type: Int,
    val inputReports: List<HidReportItemInfo>,
    val outputReports: List<HidReportItemInfo>,
    val featureReports: List<HidReportItemInfo>,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("usagePage", usagePage)
        put("usage", usage)
        put("type", type)
        put("children", JSONArray())
        put("inputReports", JSONArray().apply { inputReports.forEach { put(it.toJson()) } })
        put("outputReports", JSONArray().apply { outputReports.forEach { put(it.toJson()) } })
        put("featureReports", JSONArray().apply { featureReports.forEach { put(it.toJson()) } })
    }
}

data class ParsedHidDescriptor(
    val collections: List<ParsedHidCollection>,
    val usesReportIds: Boolean,
    val maxInputReportBytes: Int = 64,
    val maxFeatureReportBytes: Int = 64,
)

/**
 * Parses raw USB HID Report Descriptors (GET_DESCRIPTOR 0x22) into W3C WebHID
 * collection metadata, including Global PUSH/POP state stacks, 4-byte extended
 * usages, USAGE_MINIMUM fallback, and report byte sizes.
 */
object HidDescriptorParser {
    private data class GlobalState(
        var usagePage: Int = 0,
        var reportSize: Int = 0,
        var reportId: Int = 0,
        var reportCount: Int = 0,
    )

    fun parse(raw: ByteArray): ParsedHidDescriptor {
        val collections = mutableListOf<ParsedHidCollection>()
        var global = GlobalState()
        val stateStack = ArrayDeque<GlobalState>()

        val localUsages = mutableListOf<Int>()
        var localUsageMin: Int? = null
        var usesReportIds = false
        var maxInputBytes = 0
        var maxFeatureBytes = 0

        var depth = 0
        var activeUsagePage = 0
        var activeUsage = 0
        var activeType = 1
        val curIn = linkedMapOf<Int, HidReportItemInfo>()
        val curOut = linkedMapOf<Int, HidReportItemInfo>()
        val curFeat = linkedMapOf<Int, HidReportItemInfo>()

        var i = 0
        while (i < raw.size) {
            val header = raw[i].toInt() and 0xFF
            i++

            // Long item (0xFE): next byte is dataSize, followed by tag byte, then dataSize bytes
            if (header == 0xFE) {
                if (i + 1 >= raw.size) break
                val dataSize = raw[i].toInt() and 0xFF
                i += 2 + dataSize
                continue
            }

            val sizeCode = header and 0x03
            val dataSize = if (sizeCode == 3) 4 else sizeCode
            val itemType = (header shr 2) and 0x03 // 0=Main, 1=Global, 2=Local
            val itemTag = (header shr 4) and 0x0F

            if (i + dataSize > raw.size) break

            var data = 0
            for (b in 0 until dataSize) {
                data = data or ((raw[i + b].toInt() and 0xFF) shl (8 * b))
            }
            i += dataSize

            when (itemType) {
                1 -> { // Global
                    when (itemTag) {
                        0x00 -> global.usagePage = data and 0xFFFF
                        0x07 -> global.reportSize = data
                        0x08 -> {
                            global.reportId = data and 0xFF
                            if (global.reportId != 0) usesReportIds = true
                        }
                        0x09 -> global.reportCount = data
                        0x0A -> stateStack.addLast(global.copy()) // PUSH
                        0x0B -> if (stateStack.isNotEmpty()) global = stateStack.removeLast() // POP
                    }
                }

                2 -> { // Local
                    when (itemTag) {
                        0x00 -> localUsages.add(data)
                        0x01 -> if (localUsageMin == null) localUsageMin = data
                    }
                }

                0 -> { // Main
                    when (itemTag) {
                        0x0A -> { // Collection
                            if (depth == 0) {
                                val rawUsage = localUsages.firstOrNull() ?: localUsageMin ?: 0
                                if ((rawUsage ushr 16) != 0) {
                                    activeUsagePage = (rawUsage ushr 16) and 0xFFFF
                                    activeUsage = rawUsage and 0xFFFF
                                } else {
                                    activeUsagePage = global.usagePage
                                    activeUsage = rawUsage and 0xFFFF
                                }
                                activeType = data and 0xFF
                                curIn.clear()
                                curOut.clear()
                                curFeat.clear()
                            }
                            depth++
                            localUsages.clear()
                            localUsageMin = null
                        }

                        0x0C -> { // End Collection
                            depth = (depth - 1).coerceAtLeast(0)
                            if (depth == 0) {
                                collections.add(
                                    ParsedHidCollection(
                                        usagePage = activeUsagePage,
                                        usage = activeUsage,
                                        type = activeType,
                                        inputReports = curIn.values.toList(),
                                        outputReports = curOut.values.toList(),
                                        featureReports = curFeat.values.toList(),
                                    )
                                )
                            }
                            localUsages.clear()
                            localUsageMin = null
                        }

                        0x08 -> { // Input
                            val bytes = ((global.reportSize * global.reportCount) + 7) / 8
                            maxInputBytes = maxOf(maxInputBytes, bytes)
                            curIn.putIfAbsent(
                                global.reportId,
                                HidReportItemInfo(global.reportId, global.reportSize, global.reportCount)
                            )
                            localUsages.clear()
                            localUsageMin = null
                        }

                        0x09 -> { // Output
                            curOut.putIfAbsent(
                                global.reportId,
                                HidReportItemInfo(global.reportId, global.reportSize, global.reportCount)
                            )
                            localUsages.clear()
                            localUsageMin = null
                        }

                        0x0B -> { // Feature
                            val bytes = ((global.reportSize * global.reportCount) + 7) / 8
                            maxFeatureBytes = maxOf(maxFeatureBytes, bytes)
                            curFeat.putIfAbsent(
                                global.reportId,
                                HidReportItemInfo(global.reportId, global.reportSize, global.reportCount)
                            )
                            localUsages.clear()
                            localUsageMin = null
                        }
                    }
                }
            }
        }

        return ParsedHidDescriptor(
            collections = collections,
            usesReportIds = usesReportIds,
            maxInputReportBytes = maxInputBytes.coerceAtLeast(64),
            maxFeatureReportBytes = maxFeatureBytes.coerceAtLeast(64),
        )
    }
}
