package com.example.openclashband

import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * 指令分发器：将手环 interconnect 传来的 JSON 指令交给 OpenClashApiClient 执行，
 * 并通过 sendBack 回调发送回手环。
 */
class BandCommandHandler(
    private val api: OpenClashApiClient,
    private val sendBack: (String) -> Unit
) {
    private val executor = Executors.newSingleThreadExecutor()

    fun handleIncomingMessage(rawJson: String) {
        executor.execute {
            val response = try {
                val req = JSONObject(rawJson)
                when (req.optString("cmd")) {
                    "list" -> api.fetchCompactProxiesJson()
                    "switch" -> api.switchNode(
                        group = req.getString("group"),
                        nodeName = req.getString("name")
                    )
                    "delay" -> api.testGroupDelay(group = req.getString("group"))
                    else -> JSONObject()
                        .put("type", "error")
                        .put("message", "未知指令")
                        .toString()
                }
            } catch (e: Exception) {
                JSONObject()
                    .put("type", "error")
                    .put("message", e.message ?: "请求异常")
                    .toString()
            }
            sendBack(response)
        }
    }
}
