package com.example.openclashband

import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * 指令分发器：支持按组懒加载（groups / nodes），以及 switch / delay 指令。
 */
class BandCommandHandler(
    private val apiProvider: () -> OpenClashApiClient,
    private val onLog: (String) -> Unit,
    private val sendBack: (String) -> Unit
) {
    private val executor = Executors.newSingleThreadExecutor()

    fun handleIncomingMessage(rawJson: String) {
        executor.execute {
            val api = apiProvider()
            val response = try {
                val req = JSONObject(rawJson)
                val cmd = req.optString("cmd")
                onLog("收到手环指令: $cmd ${req.optString("group")}")
                when (cmd) {
                    "groups" -> api.fetchGroupsOnlyJson()
                    "nodes" -> api.fetchGroupNodesJson(req.optString("group").ifBlank { null })
                    "list" -> api.fetchGroupNodesJson(req.optString("group").ifBlank { null })
                    "switch" -> api.switchNode(
                        group = req.getString("group"),
                        nodeName = req.getString("name")
                    )
                    "delay" -> api.testGroupDelay(group = req.getString("group"))
                    else -> JSONObject()
                        .put("type", "error")
                        .put("message", "未知指令: $cmd")
                        .toString()
                }
            } catch (e: Exception) {
                val msg = e.message ?: "请求异常"
                onLog("处理失败: $msg")
                JSONObject()
                    .put("type", "error")
                    .put("message", msg)
                    .toString()
            }
            sendBack(response)
        }
    }

    fun shutdown() {
        executor.shutdownNow()
    }
}
