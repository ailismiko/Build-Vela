package com.example.openclashband

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 直连 iStoreOS OpenClash (Mihomo / Clash) External Controller REST API
 * 默认地址：http://192.168.1.156:9090
 */
class OpenClashApiClient(
    private val baseUrl: String = "http://192.168.1.156:9090",
    private val secret: String = ""
) {
    private val allowedGroupTypes = setOf("Selector", "URLTest", "Fallback")

    private fun openConnection(path: String, method: String = "GET"): HttpURLConnection {
        val url = URL(baseUrl.trimEnd('/') + path)
        return (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 5000
            readTimeout = 8000
            if (secret.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $secret")
            }
            setRequestProperty("Accept", "application/json")
        }
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        return BufferedReader(InputStreamReader(stream ?: return "", Charsets.UTF_8)).use { it.readText() }
    }

    private fun encodeSegment(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    /**
     * 拉取并精简策略组和节点列表，减少蓝牙传输体积
     */
    fun fetchCompactProxiesJson(): String {
        val conn = openConnection("/proxies", "GET")
        try {
            val code = conn.responseCode
            val body = readBody(conn)
            if (code !in 200..299) {
                return JSONObject().put("type", "error").put("message", "HTTP $code").toString()
            }
            val root = JSONObject(body).getJSONObject("proxies")
            val groupsArray = JSONArray()
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val obj = root.optJSONObject(key) ?: continue
                val type = obj.optString("type")
                if (type !in allowedGroupTypes) continue
                if (obj.optBoolean("hidden", false)) continue

                val allArr = obj.optJSONArray("all") ?: continue
                val nodesArr = JSONArray()
                for (i in 0 until allArr.length()) {
                    val nodeName = allArr.optString(i)
                    val nodeObj = root.optJSONObject(nodeName)
                    val delay = extractLastDelay(nodeObj)
                    nodesArr.put(
                        JSONObject()
                            .put("name", nodeName)
                            .put("delay", delay)
                    )
                }

                groupsArray.put(
                    JSONObject()
                        .put("name", key)
                        .put("type", type)
                        .put("now", obj.optString("now", ""))
                        .put("nodes", nodesArr)
                )
            }

            return JSONObject()
                .put("type", "proxies")
                .put("groups", groupsArray)
                .toString()
        } finally {
            conn.disconnect()
        }
    }

    private fun extractLastDelay(nodeObj: JSONObject?): Int {
        if (nodeObj == null) return 0
        val history = nodeObj.optJSONArray("history") ?: return 0
        if (history.length() == 0) return 0
        return history.optJSONObject(history.length() - 1)?.optInt("delay", 0) ?: 0
    }

    /**
     * 切换策略组中的当前节点
     */
    fun switchNode(group: String, nodeName: String): String {
        val conn = openConnection("/proxies/${encodeSegment(group)}", "PUT").apply {
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(JSONObject().put("name", nodeName).toString())
            }
            val code = conn.responseCode
            return if (code in 200..299) {
                JSONObject()
                    .put("type", "switch_ok")
                    .put("group", group)
                    .put("name", nodeName)
                    .toString()
            } else {
                JSONObject()
                    .put("type", "error")
                    .put("message", "切换失败 HTTP $code")
                    .toString()
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 对指定策略组执行整组延迟测速
     */
    fun testGroupDelay(
        group: String,
        testUrl: String = "http://www.gstatic.com/generate_204",
        timeoutMs: Int = 5000
    ): String {
        val encodedUrl = encodeSegment(testUrl)
        val conn = openConnection("/group/${encodeSegment(group)}/delay?url=$encodedUrl&timeout=$timeoutMs", "GET")
        try {
            val code = conn.responseCode
            val body = readBody(conn)
            return if (code in 200..299) {
                JSONObject()
                    .put("type", "delay_result")
                    .put("group", group)
                    .put("delays", JSONObject(body))
                    .toString()
            } else {
                JSONObject()
                    .put("type", "error")
                    .put("message", "测速失败 HTTP $code")
                    .toString()
            }
        } finally {
            conn.disconnect()
        }
    }
}
