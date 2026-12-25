package com.annru.busbridge

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.concurrent.Executors

class BusAccessibilityService : AccessibilityService() {

    private val executor = Executors.newSingleThreadExecutor()
    private var lastPostAt = 0L
    private var lastSignature = ""

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isWithinWorkdayWindow()) return
        val root = rootInActiveWindow ?: return
        val texts = mutableListOf<String>()
        collectTexts(root, texts)
        if (texts.isEmpty()) return

        val prefs = getSharedPreferences("bus_bridge", Context.MODE_PRIVATE)
        val lineKeyword = prefs.getString("line_keyword", "706") ?: "706"
        val joined = texts.joinToString(" | ")
        if (lineKeyword.isNotBlank() && !joined.contains(lineKeyword)) {
            return
        }

        val parsed = parseBusMinutes(texts) ?: return
        val sig = "${parsed.next1Min},${parsed.next2Min},${parsed.next1Stops},${parsed.next2Stops},${parsed.next1Dist},${parsed.next2Dist}"
        val now = System.currentTimeMillis()
        if (sig == lastSignature && now - lastPostAt < 15_000L) {
            return
        }
        if (now - lastPostAt < 4_000L) {
            return
        }

        lastSignature = sig
        lastPostAt = now

        val serverUrl = (prefs.getString("server_url", DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL).trimEnd('/')
        val rawSnippet = texts.filter {
            it.contains("分") || it.contains("站") || it.contains(lineKeyword) || it.contains("到站")
        }.take(10).joinToString(" / ")

        executor.execute {
            val ok = postBusReport(serverUrl, parsed, rawSnippet)
            prefs.edit()
                .putString("last_status", if (ok) "上报成功: 最近${parsed.next1Min}分" else "上报失败，请检查局域网地址")
                .putLong("last_report_at", System.currentTimeMillis())
                .apply()
        }
    }

    override fun onInterrupt() {}

    private fun collectTexts(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null) return
        val t = node.text?.toString()?.trim()
        if (!t.isNullOrEmpty()) out.add(t)
        val cd = node.contentDescription?.toString()?.trim()
        if (!cd.isNullOrEmpty() && cd != t) out.add(cd)
        for (i in 0 until node.childCount) {
            collectTexts(node.getChild(i), out)
        }
    }

    data class ParsedBus(
        val next1Min: Int,
        val next2Min: Int?,
        val next1Stops: Int?,
        val next2Stops: Int?,
        val next1Dist: String = "",
        val next2Dist: String = ""
    )

    private data class BusEntry(
        val min: Int,
        var stops: Int?,
        val dist: String
    )

    companion object {
        const val DEFAULT_SERVER_URL = "http://192.168.3.144:8080"

        fun isWithinWorkdayWindow(): Boolean {
            val cal = Calendar.getInstance()
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            if (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY) return false
            val mins = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
            return mins in (7 * 60)..(9 * 60)
        }

        private val MIN_REGEX = Regex("""(\d{1,3})\s*分钟""")
        private val STOP_REGEX = Regex("""(\d{1,2})\s*站""")
        private val DIST_REGEX = Regex("""(\d+(?:\.\d+)?\s*(?:公里|km|米|m))""", RegexOption.IGNORE_CASE)

        fun parseBusMinutes(texts: List<String>): ParsedBus? {
            // 1. Prefer structured Baidu Map bus cards (e.g. ["6分钟","4站","2.0公里"])
            val entries = mutableListOf<BusEntry>()
            for (i in texts.indices) {
                val t = texts[i]
                val hasMin = MIN_REGEX.containsMatchIn(t) || t.contains("即将到站") || t.contains("已到站")
                val hasStopOrDist = STOP_REGEX.containsMatchIn(t) || DIST_REGEX.containsMatchIn(t)
                if (hasMin && hasStopOrDist) {
                    val mVal = if (t.contains("即将到站") || t.contains("已到站")) {
                        0
                    } else {
                        MIN_REGEX.find(t)?.groupValues?.get(1)?.toIntOrNull()
                    }
                    if (mVal != null && mVal in 0..180) {
                        var sVal = STOP_REGEX.find(t)?.groupValues?.get(1)?.toIntOrNull()
                        val dVal = DIST_REGEX.find(t)?.groupValues?.get(1)?.replace(" ", "") ?: ""
                        // Look ahead 1..3 sibling nodes for screen-visible stop count (e.g. "3站" right after ["6分钟","4站","2.0公里"])
                        for (j in (i + 1)..minOf(i + 3, texts.lastIndex)) {
                            val nextT = texts[j].trim()
                            if (MIN_REGEX.containsMatchIn(nextT) && DIST_REGEX.containsMatchIn(nextT)) break
                            val standaloneStop = Regex("""^(\d{1,2})\s*站$""").find(nextT)?.groupValues?.get(1)?.toIntOrNull()
                            if (standaloneStop != null && (sVal == null || standaloneStop == sVal - 1)) {
                                sVal = standaloneStop
                                break
                            }
                        }
                        if (entries.none { it.min == mVal && it.dist == dVal }) {
                            entries.add(BusEntry(mVal, sVal, dVal))
                        }
                    }
                }
            }

            if (entries.isNotEmpty()) {
                val sorted = entries.sortedBy { it.min }
                val e1 = sorted[0]
                val e2 = sorted.getOrNull(1)
                return ParsedBus(
                    next1Min = e1.min,
                    next2Min = e2?.min,
                    next1Stops = e1.stops,
                    next2Stops = e2?.stops,
                    next1Dist = e1.dist,
                    next2Dist = e2?.dist ?: ""
                )
            }

            // 2. Fallback: plain text scan
            val mins = mutableListOf<Int>()
            val stops = mutableListOf<Int>()
            val dists = mutableListOf<String>()
            for (t in texts) {
                if (t.contains("即将到站") || t.contains("已到站") || t.contains("进站")) {
                    if (!mins.contains(0)) mins.add(0)
                }
                MIN_REGEX.findAll(t).forEach { m ->
                    val v = m.groupValues[1].toIntOrNull()
                    if (v != null && v in 0..180) mins.add(v)
                }
                STOP_REGEX.findAll(t).forEach { m ->
                    val v = m.groupValues[1].toIntOrNull()
                    if (v != null && v in 0..60) stops.add(v)
                }
                DIST_REGEX.findAll(t).forEach { m ->
                    dists.add(m.groupValues[1].replace(" ", ""))
                }
            }
            if (mins.isEmpty()) return null
            val sortedMins = mins.distinct().sorted()
            return ParsedBus(
                next1Min = sortedMins[0],
                next2Min = sortedMins.getOrNull(1),
                next1Stops = stops.getOrNull(0),
                next2Stops = stops.getOrNull(1),
                next1Dist = dists.getOrNull(0) ?: "",
                next2Dist = dists.getOrNull(1) ?: ""
            )
        }

        fun postBusReport(serverUrl: String, data: ParsedBus, rawText: String): Boolean {
            return try {
                val url = URL("$serverUrl/api/bus/report")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = 5000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                val body = JSONObject().apply {
                    put("next1_min", data.next1Min)
                    if (data.next2Min != null) put("next2_min", data.next2Min)
                    if (data.next1Stops != null) put("next1_stops", data.next1Stops)
                    if (data.next2Stops != null) put("next2_stops", data.next2Stops)
                    if (data.next1Dist.isNotEmpty()) put("next1_dist", data.next1Dist)
                    if (data.next2Dist.isNotEmpty()) put("next2_dist", data.next2Dist)
                    put("source", "phone")
                    put("raw_text", rawText)
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                    it.write(body.toString())
                }
                val code = conn.responseCode
                conn.disconnect()
                code in 200..299
            } catch (_: Exception) {
                false
            }
        }
    }
}
