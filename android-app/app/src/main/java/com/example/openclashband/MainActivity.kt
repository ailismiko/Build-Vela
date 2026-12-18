package com.example.openclashband

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.xiaomi.xms.wearable.Wearable
import com.xiaomi.xms.wearable.auth.Permission
import com.xiaomi.xms.wearable.message.OnMessageReceivedListener
import java.util.concurrent.Executors

/**
 * 小米手环 11 NFC × OpenClash 桥接端
 * 已接入 xms-wearable-lib_1.4_release.aar，支持：
 * 1. 配置并保存 OpenClash API 地址与 Secret
 * 2. 测试局域网拉取 20 个策略组
 * 3. 连接手环、申请 DEVICE_MANAGER 权限、监听手环指令并回传精简 JSON
 */
class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var urlInput: EditText
    private lateinit var secretInput: EditText
    private lateinit var bandStatusView: TextView
    private lateinit var logView: TextView

    private var connectedNodeId: String? = null
    private var listenerRegistered = false
    private lateinit var commandHandler: BandCommandHandler

    private val messageListener = OnMessageReceivedListener { nodeId, message ->
        val raw = String(message, Charsets.UTF_8)
        connectedNodeId = nodeId
        commandHandler.handleIncomingMessage(raw)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("openclash_bridge", Context.MODE_PRIVATE)
        val savedUrl = prefs.getString("base_url", "http://192.168.1.156:9090") ?: "http://192.168.1.156:9090"
        val savedSecret = prefs.getString("secret", "") ?: ""

        commandHandler = BandCommandHandler(
            apiProvider = {
                val p = getSharedPreferences("openclash_bridge", Context.MODE_PRIVATE)
                OpenClashApiClient(
                    baseUrl = p.getString("base_url", "http://192.168.1.156:9090") ?: "http://192.168.1.156:9090",
                    secret = p.getString("secret", "") ?: ""
                )
            },
            onLog = { msg -> appendLog(msg) },
            sendBack = { json -> sendToBand(json) }
        )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1117"))
            setPadding(48, 84, 48, 48)
        }

        val title = TextView(this).apply {
            text = "OpenClash × 小米手环11 桥接"
            textSize = 20f
            setTextColor(Color.parseColor("#F0F6FC"))
            setPadding(0, 0, 0, 16)
        }

        bandStatusView = TextView(this).apply {
            text = "手环状态：未连接"
            textSize = 13f
            setTextColor(Color.parseColor("#D29922"))
            setPadding(0, 0, 0, 20)
        }

        val urlLabel = TextView(this).apply {
            text = "OpenClash API 地址"
            textSize = 13f
            setTextColor(Color.parseColor("#8B949E"))
        }

        urlInput = EditText(this).apply {
            setText(savedUrl)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#6E7681"))
            setBackgroundColor(Color.parseColor("#161B22"))
            setPadding(24, 20, 24, 20)
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }

        val secretLabel = TextView(this).apply {
            text = "Dashboard Secret（未设置可留空）"
            textSize = 13f
            setTextColor(Color.parseColor("#8B949E"))
            setPadding(0, 20, 0, 0)
        }

        secretInput = EditText(this).apply {
            setText(savedSecret)
            hint = "留空表示无密钥"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#6E7681"))
            setBackgroundColor(Color.parseColor("#161B22"))
            setPadding(24, 20, 24, 20)
        }

        val testBtn = Button(this).apply {
            text = "保存并测试 OpenClash 连接"
            setBackgroundColor(Color.parseColor("#1F6FEB"))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 24 }
            setOnClickListener { testConnection() }
        }

        val connectBandBtn = Button(this).apply {
            text = "连接手环并开启蓝牙监听"
            setBackgroundColor(Color.parseColor("#238636"))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 16
                bottomMargin = 20
            }
            setOnClickListener { connectBand() }
        }

        logView = TextView(this).apply {
            text = "准备就绪。建议先点“保存并测试”，再点“连接手环”。"
            textSize = 13f
            setTextColor(Color.parseColor("#C9D1D9"))
            setBackgroundColor(Color.parseColor("#161B22"))
            setPadding(24, 24, 24, 24)
        }

        val scroll = ScrollView(this).apply {
            addView(logView)
        }

        root.addView(title)
        root.addView(bandStatusView)
        root.addView(urlLabel)
        root.addView(urlInput)
        root.addView(secretLabel)
        root.addView(secretInput)
        root.addView(testBtn)
        root.addView(connectBandBtn)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        setContentView(root)
    }

    private fun saveConfig(): Pair<String, String> {
        val url = urlInput.text.toString().trim()
        val secret = secretInput.text.toString().trim()
        getSharedPreferences("openclash_bridge", Context.MODE_PRIVATE).edit()
            .putString("base_url", url)
            .putString("secret", secret)
            .apply()
        return url to secret
    }

    private fun testConnection() {
        val (url, secret) = saveConfig()
        logView.text = "正在连接 $url ..."
        executor.execute {
            val api = OpenClashApiClient(baseUrl = url, secret = secret)
            val summary = try {
                api.fetchCompactProxiesSummary()
            } catch (e: Exception) {
                "请求失败：${e.message ?: "连接异常"}"
            }
            runOnUiThread { logView.text = summary }
        }
    }

    private fun connectBand() {
        saveConfig()
        appendLog("正在查找已连接的小米手环...")
        try {
            Wearable.getNodeApi(this).connectedNodes
                .addOnSuccessListener { nodes ->
                    if (nodes.isNullOrEmpty()) {
                        runOnUiThread {
                            bandStatusView.text = "手环状态：未发现已连接设备"
                            bandStatusView.setTextColor(Color.parseColor("#F85149"))
                        }
                        appendLog("未找到已连接设备，请确认小米运动健康已连接手环。")
                        return@addOnSuccessListener
                    }
                    val node = nodes[0]
                    val nodeId = node.id
                    connectedNodeId = nodeId
                    appendLog("找到设备: ${node.name} ($nodeId)")
                    ensurePermissionAndListen(nodeId)
                }
                .addOnFailureListener { e ->
                    appendLog("获取设备失败: ${e.message}")
                }
        } catch (e: Exception) {
            appendLog("调用 Wearable SDK 失败: ${e.message}")
        }
    }

    private fun ensurePermissionAndListen(nodeId: String) {
        val authApi = Wearable.getAuthApi(this)
        authApi.checkPermission(nodeId, Permission.DEVICE_MANAGER)
            .addOnSuccessListener { granted ->
                if (granted == true) {
                    startMessageListener(nodeId)
                } else {
                    appendLog("正在向手环申请 DEVICE_MANAGER 权限...")
                    authApi.requestPermission(nodeId, Permission.DEVICE_MANAGER, Permission.NOTIFY)
                        .addOnSuccessListener {
                            appendLog("权限申请成功！")
                            startMessageListener(nodeId)
                        }
                        .addOnFailureListener { e ->
                            appendLog("权限申请失败: ${e.message}")
                        }
                }
            }
            .addOnFailureListener { e ->
                appendLog("权限检查失败: ${e.message}")
            }
    }

    private fun startMessageListener(nodeId: String) {
        Wearable.getMessageApi(this).addListener(nodeId, messageListener)
            .addOnSuccessListener {
                listenerRegistered = true
                runOnUiThread {
                    bandStatusView.text = "手环状态：已连接并监听中"
                    bandStatusView.setTextColor(Color.parseColor("#3FB950"))
                }
                appendLog("蓝牙消息监听已开启！现在请在手环上打开 OpenClash。")
            }
            .addOnFailureListener { e ->
                appendLog("开启监听失败: ${e.message}")
            }
    }

    private fun sendToBand(json: String) {
        val nodeId = connectedNodeId
        if (nodeId.isNullOrBlank()) {
            appendLog("无法回传：手环未连接")
            return
        }
        val bytes = json.toByteArray(Charsets.UTF_8)
        Wearable.getMessageApi(this).sendMessage(nodeId, bytes)
            .addOnSuccessListener {
                appendLog("已回传 ${bytes.size} bytes 到手环")
            }
            .addOnFailureListener { e ->
                appendLog("回传手环失败: ${e.message}")
            }
    }

    private fun appendLog(line: String) {
        runOnUiThread {
            val prev = logView.text?.toString() ?: ""
            val lines = (prev.lines().takeLast(25) + line).joinToString("\n")
            logView.text = lines
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        val nodeId = connectedNodeId
        if (listenerRegistered && !nodeId.isNullOrBlank()) {
            try {
                Wearable.getMessageApi(this).removeListener(nodeId, messageListener)
            } catch (_: Exception) {
            }
        }
        commandHandler.shutdown()
        executor.shutdownNow()
    }
}
