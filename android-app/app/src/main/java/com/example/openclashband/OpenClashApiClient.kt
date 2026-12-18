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
 * 已针对小米手环蓝牙 interconnect 做按组懒加载优化，避免 1400+ 节点一次性超包。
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

    private fun extractLastDelay(nodeObj: JSONObject?): Int {
        if (nodeObj == null) return 0
        val history = nodeObj.optJSONArray("history") ?: return 0
        if (history.length() == 0) return 0
        return history.optJSONObject(history.length() - 1)?.optInt("delay", 0) ?: 0
    }

    private fun fetchRawProxiesRoot(): Pair<Int, JSONObject?> {
        val conn = openConnection("/proxies", "GET")
        try {
            val code = conn.responseCode
            val body = readBody(conn)
            if (code !in 200..299) return code to null
            return code to JSONObject(body).getJSONObject("proxies")
        } finally {
            conn.disconnect()
        }
    }

    private fun collectGroups(root: JSONObject): List<JSONObject> {
        val list = mutableListOf<JSONObject>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val obj = root.optJSONObject(key) ?: continue
            val type = obj.optString("type")
            if (type !in allowedGroupTypes) continue
            if (obj.optBoolean("hidden", false)) continue
            if (obj.optJSONArray("all") == null) continue
            list.add(
                JSONObject()
                    .put("name", key)
                    .put("type", type)
                    .put("now", obj.optString("now", ""))
                    .put("count", obj.optJSONArray("all")?.length() ?: 0)
            )
        }
        // 让包含“节点选择”的策略组排在最前面
        list.sortByDescending { if (it.optString("name").contains("节点选择")) 1 else 0 }
        return list
    }

    /**
     * 仅返回策略组列表（极小 JSON，适合蓝牙传输）
     */
    fun fetchGroupsOnlyJson(): String {
        val (code, root) = fetchRawProxiesRoot()
        if (root == null) {
            return JSONObject().put("type", "error").put("message", "HTTP $code").toString()
        }
        val arr = JSONArray()
        collectGroups(root).forEach { arr.put(it) }
        return JSONObject()
            .put("type", "groups")
            .put("groups", arr)
            .toString()
    }

    /**
     * 按需拉取单个策略组内的节点列表与最近延迟；不传 groupName 时默认匹配“节点选择”
     */
    fun fetchGroupNodesJson(requestedGroup: String? = null): String {
        val (code, root) = fetchRawProxiesRoot()
        if (root == null) {
            return JSONObject().put("type", "error").put("message", "HTTP $code").toString()
        }
        val groups = collectGroups(root)
        if (groups.isEmpty()) {
            return JSONObject().put("type", "error").put("message", "未找到策略组").toString()
        }

        val targetName = when {
            !requestedGroup.isNullOrBlank() && root.has(requestedGroup) -> requestedGroup
            else -> groups.firstOrNull { it.optString("name").contains("节点选择") }?.optString("name")
                ?: groups.first().optString("name")
        }

        val groupObj = root.getJSONObject(targetName)
        val allArr = groupObj.optJSONArray("all") ?: JSONArray()
        val nodesArr = JSONArray()
        for (i in 0 until allArr.length()) {
            val nodeName = allArr.optString(i)
            val nodeObj = root.optJSONObject(nodeName)
            nodesArr.put(
                JSONObject()
                    .put("name", nodeName)
                    .put("delay", extractLastDelay(nodeObj))
            )
        }

        return JSONObject()
            .put("type", "nodes")
            .put("group", targetName)
            .put("now", groupObj.optString("now", ""))
            .put("nodes", nodesArr)
            .toString()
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

    /**
     * 供手机端界面测试按钮使用：拉取精简策略组摘要
     */
    fun fetchCompactProxiesSummary(): String {
        val (code, root) = fetchRawProxiesRoot()
        if (root == null) return "请求失败：HTTP $code"
        val groups = collectGroups(root)
        return buildString {
            appendLine("连接成功！共读取到 ${groups.size} 个策略组：")
            for (g in groups) {
                appendLine("• ${g.optString("name")} (${g.optString("type")}) -> 当前: ${g.optString("now")} [共 ${g.optInt("count")} 节点]")
            }
        }
    }
}
