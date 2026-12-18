package com.example.openclashband

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.xiaomi.xms.wearable.Wearable
import com.xiaomi.xms.wearable.auth.Permission
import com.xiaomi.xms.wearable.message.OnMessageReceivedListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * OpenClash 移动端 Zashboard 精简控制界面（同时保留小米手环 11 NFC 蓝牙互联入口）：
 * 1. 自动加载并默认选中“节点选择”策略组，点击组名可弹出选择全部策略组
 * 2. 一键刷新 / 整组测速，延迟按绿/黄/红着色
 * 3. 点击任意节点卡片立即切换
 * 4. 右上角“设置”展开 API 地址、Secret 及手环蓝牙互联开关
 */
class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()

    private lateinit var settingsPanel: LinearLayout
    private lateinit var urlInput: EditText
    private lateinit var secretInput: EditText
    private lateinit var bandStatusView: TextView
    private lateinit var groupTitleView: TextView
    private lateinit var statusView: TextView
    private lateinit var nodesContainer: LinearLayout
    private lateinit var delayBtn: Button

    private var groups: List<GroupSummary> = emptyList()
    private var groupIndex = 0
    private var currentGroupName = ""
    private var currentSelected = ""
    private var currentNodes: List<NodeEntry> = emptyList()
    private var isTesting = false

    private var connectedNodeId: String? = null
    private var listenerRegistered = false
    private lateinit var commandHandler: BandCommandHandler

    private data class GroupSummary(val name: String, val type: String, val now: String, val count: Int)
    private data class NodeEntry(val name: String, val delay: Int)

    private val messageListener = OnMessageReceivedListener { nodeId, message ->
        val raw = String(message, Charsets.UTF_8)
        connectedNodeId = nodeId
        commandHandler.handleIncomingMessage(raw)
    }

    private fun roundedBg(fillHex: String, radiusDp: Int, strokeHex: String? = null): GradientDrawable {
        val density = resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * density
            setColor(Color.parseColor(fillHex))
            if (strokeHex != null) {
                setStroke((1 * density).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("openclash_bridge", Context.MODE_PRIVATE)
        val savedUrl = prefs.getString("base_url", "http://192.168.1.156:9090") ?: "http://192.168.1.156:9090"
        val savedSecret = prefs.getString("secret", "") ?: ""

        commandHandler = BandCommandHandler(
            apiProvider = { buildApi() },
            onLog = { msg -> runOnUiThread { statusView.text = msg } },
            sendBack = { json -> sendToBand(json) }
        )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1117"))
            setPadding(dp(14), dp(36), dp(14), dp(12))
        }

        // 顶部标题栏
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val titleView = TextView(this).apply {
            text = "OpenClash Proxies"
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F0F6FC"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val settingsToggle = Button(this).apply {
            text = "设置"
            textSize = 13f
            setTextColor(Color.parseColor("#C9D1D9"))
            background = roundedBg("#21262D", 8)
            setPadding(dp(12), 0, dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34))
            setOnClickListener {
                settingsPanel.visibility = if (settingsPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }
        topBar.addView(titleView)
        topBar.addView(settingsToggle)
        root.addView(topBar)

        // 可折叠设置面板（API / Secret / 蓝牙桥接）
        settingsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#161B22", 12, "#30363D")
            setPadding(dp(12), dp(12), dp(12), dp(12))
            visibility = if (savedSecret.isBlank()) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        val urlLabel = TextView(this).apply {
            text = "OpenClash API 地址"
            textSize = 12f
            setTextColor(Color.parseColor("#8B949E"))
        }
        urlInput = EditText(this).apply {
            setText(savedUrl)
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#6E7681"))
            background = roundedBg("#0D1117", 8, "#30363D")
            setPadding(dp(10), dp(8), dp(10), dp(8))
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4); bottomMargin = dp(8) }
        }

        val secretLabel = TextView(this).apply {
            text = "Dashboard Secret"
            textSize = 12f
            setTextColor(Color.parseColor("#8B949E"))
        }
        secretInput = EditText(this).apply {
            setText(savedSecret)
            hint = "未设置可留空"
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#6E7681"))
            background = roundedBg("#0D1117", 8, "#30363D")
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4); bottomMargin = dp(10) }
        }

        val settingsBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val saveBtn = Button(this).apply {
            text = "保存并加载"
            textSize = 13f
            setTextColor(Color.WHITE)
            background = roundedBg("#1F6FEB", 8)
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(6) }
            setOnClickListener {
                saveConfig()
                settingsPanel.visibility = View.GONE
                loadGroups()
            }
        }
        val connectBandBtn = Button(this).apply {
            text = "连接手环"
            textSize = 13f
            setTextColor(Color.WHITE)
            background = roundedBg("#238636", 8)
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(6) }
            setOnClickListener { connectBand() }
        }
        settingsBtnRow.addView(saveBtn)
        settingsBtnRow.addView(connectBandBtn)

        bandStatusView = TextView(this).apply {
            text = "手环蓝牙：待连接（如未在开放平台备案将提示指纹校验失败）"
            textSize = 11f
            setTextColor(Color.parseColor("#8B949E"))
            setPadding(0, dp(8), 0, 0)
        }

        settingsPanel.addView(urlLabel)
        settingsPanel.addView(urlInput)
        settingsPanel.addView(secretLabel)
        settingsPanel.addView(secretInput)
        settingsPanel.addView(settingsBtnRow)
        settingsPanel.addView(bandStatusView)
        root.addView(settingsPanel)

        // 策略组切换栏
        val groupBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg("#161B22", 12, "#30363D")
            setPadding(dp(6), dp(4), dp(6), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(46)
            )
        }
        val prevBtn = TextView(this).apply {
            text = "<"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#58A6FF"))
            layoutParams = LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.MATCH_PARENT)
            setOnClickListener { stepGroup(-1) }
        }
        groupTitleView = TextView(this).apply {
            text = "点击加载策略组"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor("#F0F6FC"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener { showGroupPicker() }
        }
        val nextBtn = TextView(this).apply {
            text = ">"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#58A6FF"))
            layoutParams = LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.MATCH_PARENT)
            setOnClickListener { stepGroup(1) }
        }
        groupBar.addView(prevBtn)
        groupBar.addView(groupTitleView)
        groupBar.addView(nextBtn)
        root.addView(groupBar)

        // 操作栏：刷新 / 整组测速
        val actionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val refreshBtn = Button(this).apply {
            text = "刷新节点"
            textSize = 14f
            setTextColor(Color.parseColor("#C9D1D9"))
            background = roundedBg("#21262D", 10)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(6) }
            setOnClickListener {
                if (currentGroupName.isBlank()) loadGroups() else loadNodes(currentGroupName)
            }
        }
        delayBtn = Button(this).apply {
            text = "整组测速"
            textSize = 14f
            setTextColor(Color.WHITE)
            background = roundedBg("#1F6FEB", 10)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(6) }
            setOnClickListener { testGroupDelay() }
        }
        actionBar.addView(refreshBtn)
        actionBar.addView(delayBtn)
        root.addView(actionBar)

        // 状态行
        statusView = TextView(this).apply {
            text = "正在加载..."
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#8B949E"))
            setPadding(0, dp(8), 0, dp(6))
        }
        root.addView(statusView)

        // 节点滚动列表
        nodesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(this).apply {
            addView(nodesContainer)
        }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        setContentView(root)

        if (savedUrl.isNotBlank()) {
            loadGroups()
        }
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

    private fun buildApi(): OpenClashApiClient {
        val p = getSharedPreferences("openclash_bridge", Context.MODE_PRIVATE)
        return OpenClashApiClient(
            baseUrl = p.getString("base_url", "http://192.168.1.156:9090") ?: "http://192.168.1.156:9090",
            secret = p.getString("secret", "") ?: ""
        )
    }

    private fun loadGroups() {
        statusView.text = "正在读取策略组..."
        executor.execute {
            val raw = try {
                buildApi().fetchGroupsOnlyJson()
            } catch (e: Exception) {
                JSONObject().put("type", "error").put("message", e.message ?: "连接失败").toString()
            }
            runOnUiThread {
                val obj = JSONObject(raw)
                if (obj.optString("type") != "groups") {
                    statusView.text = "加载失败：${obj.optString("message")}"
                    settingsPanel.visibility = View.VISIBLE
                    return@runOnUiThread
                }
                val arr = obj.optJSONArray("groups") ?: JSONArray()
                val list = mutableListOf<GroupSummary>()
                for (i in 0 until arr.length()) {
                    val g = arr.getJSONObject(i)
                    list.add(
                        GroupSummary(
                            name = g.optString("name"),
                            type = g.optString("type"),
                            now = g.optString("now"),
                            count = g.optInt("count")
                        )
                    )
                }
                groups = list
                if (groups.isEmpty()) {
                    statusView.text = "未找到可用策略组"
                    return@runOnUiThread
                }
                groupIndex = groups.indexOfFirst { it.name.contains("节点选择") }.coerceAtLeast(0)
                val target = groups[groupIndex]
                currentGroupName = target.name
                currentSelected = target.now
                groupTitleView.text = currentGroupName
                loadNodes(currentGroupName)
            }
        }
    }

    private fun loadNodes(groupName: String) {
        statusView.text = "正在加载节点..."
        executor.execute {
            val raw = try {
                buildApi().fetchGroupNodesJson(groupName)
            } catch (e: Exception) {
                JSONObject().put("type", "error").put("message", e.message ?: "加载失败").toString()
            }
            runOnUiThread {
                val obj = JSONObject(raw)
                if (obj.optString("type") != "nodes") {
                    statusView.text = "加载失败：${obj.optString("message")}"
                    return@runOnUiThread
                }
                currentGroupName = obj.optString("group", groupName)
                currentSelected = obj.optString("now", "")
                val arr = obj.optJSONArray("nodes") ?: JSONArray()
                val list = mutableListOf<NodeEntry>()
                for (i in 0 until arr.length()) {
                    val n = arr.getJSONObject(i)
                    list.add(NodeEntry(n.optString("name"), n.optInt("delay", 0)))
                }
                currentNodes = list
                groupTitleView.text = currentGroupName
                statusView.text = "共 ${currentNodes.size} 个节点 · 当前: $currentSelected"
                renderNodes()
            }
        }
    }

    private fun stepGroup(delta: Int) {
        if (groups.isEmpty()) return
        groupIndex = (groupIndex + delta + groups.size) % groups.size
        currentGroupName = groups[groupIndex].name
        currentSelected = groups[groupIndex].now
        groupTitleView.text = currentGroupName
        loadNodes(currentGroupName)
    }

    private fun showGroupPicker() {
        if (groups.isEmpty()) {
            loadGroups()
            return
        }
        val labels = groups.map { "${it.name}  [${it.count}]" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("选择策略组")
            .setItems(labels) { _, which ->
                groupIndex = which
                currentGroupName = groups[which].name
                currentSelected = groups[which].now
                groupTitleView.text = currentGroupName
                loadNodes(currentGroupName)
            }
            .show()
    }

    private fun switchNode(nodeName: String) {
        if (nodeName == currentSelected) return
        statusView.text = "正在切换到 $nodeName ..."
        executor.execute {
            val raw = try {
                buildApi().switchNode(currentGroupName, nodeName)
            } catch (e: Exception) {
                JSONObject().put("type", "error").put("message", e.message ?: "切换失败").toString()
            }
            runOnUiThread {
                val obj = JSONObject(raw)
                if (obj.optString("type") == "switch_ok") {
                    currentSelected = nodeName
                    statusView.text = "已切换: $nodeName"
                    Toast.makeText(this, "已切换到 $nodeName", Toast.LENGTH_SHORT).show()
                    renderNodes()
                } else {
                    statusView.text = "切换失败：${obj.optString("message")}"
                    Toast.makeText(this, statusView.text, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun testGroupDelay() {
        if (isTesting || currentGroupName.isBlank()) return
        isTesting = true
        delayBtn.text = "测速中..."
        statusView.text = "正在对 $currentGroupName 整组测速..."
        executor.execute {
            val raw = try {
                buildApi().testGroupDelay(currentGroupName)
            } catch (e: Exception) {
                JSONObject().put("type", "error").put("message", e.message ?: "测速失败").toString()
            }
            runOnUiThread {
                isTesting = false
                delayBtn.text = "整组测速"
                val obj = JSONObject(raw)
                if (obj.optString("type") == "delay_result") {
                    val delays = obj.optJSONObject("delays") ?: JSONObject()
                    currentNodes = currentNodes.map { item ->
                        NodeEntry(item.name, if (delays.has(item.name)) delays.optInt(item.name, 0) else 0)
                    }.sortedBy { if (it.delay > 0) it.delay else Int.MAX_VALUE }
                    statusView.text = "测速完成（已按延迟排序）"
                    Toast.makeText(this, "测速完成", Toast.LENGTH_SHORT).show()
                    renderNodes()
                } else {
                    statusView.text = "测速失败：${obj.optString("message")}"
                }
            }
        }
    }

    private fun delayColor(delay: Int): String = when {
        delay <= 0 -> "#8B949E"
        delay < 150 -> "#3FB950"
        delay < 300 -> "#D29922"
        else -> "#F85149"
    }

    private fun renderNodes() {
        nodesContainer.removeAllViews()
        for (item in currentNodes) {
            val isActive = item.name == currentSelected
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (isActive) roundedBg("#172A45", 10, "#388BFD") else roundedBg("#161B22", 10, "#21262D")
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener { switchNode(item.name) }
            }

            val nameView = TextView(this).apply {
                text = if (isActive) "● ${item.name}" else item.name
                textSize = 14f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(Color.parseColor(if (isActive) "#F0F6FC" else "#C9D1D9"))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = dp(8)
                }
            }

            val delayText = TextView(this).apply {
                text = if (item.delay > 0) "${item.delay} ms" else "--"
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor(delayColor(item.delay)))
            }

            card.addView(nameView)
            card.addView(delayText)
            nodesContainer.addView(card)
        }
    }

    private fun connectBand() {
        saveConfig()
        bandStatusView.text = "手环蓝牙：正在查找设备..."
        try {
            Wearable.getNodeApi(this).connectedNodes
                .addOnSuccessListener { nodes ->
                    if (nodes.isNullOrEmpty()) {
                        runOnUiThread { bandStatusView.text = "手环蓝牙：未发现已连接设备" }
                        return@addOnSuccessListener
                    }
                    val node = nodes[0]
                    connectedNodeId = node.id
                    Wearable.getAuthApi(this).checkPermission(node.id, Permission.DEVICE_MANAGER)
                        .addOnSuccessListener { granted ->
                            if (granted == true) {
                                startMessageListener(node.id)
                            } else {
                                Wearable.getAuthApi(this)
                                    .requestPermission(node.id, Permission.DEVICE_MANAGER, Permission.NOTIFY)
                                    .addOnSuccessListener { startMessageListener(node.id) }
                                    .addOnFailureListener { e ->
                                        runOnUiThread { bandStatusView.text = "手环授权失败: ${e.message}" }
                                    }
                            }
                        }
                        .addOnFailureListener { e ->
                            runOnUiThread { bandStatusView.text = "手环指纹校验失败: ${e.message}" }
                        }
                }
                .addOnFailureListener { e ->
                    runOnUiThread { bandStatusView.text = "获取手环失败: ${e.message}" }
                }
        } catch (e: Exception) {
            bandStatusView.text = "SDK 异常: ${e.message}"
        }
    }

    private fun startMessageListener(nodeId: String) {
        Wearable.getMessageApi(this).addListener(nodeId, messageListener)
            .addOnSuccessListener {
                listenerRegistered = true
                runOnUiThread {
                    bandStatusView.text = "手环蓝牙：已连接并监听中"
                    bandStatusView.setTextColor(Color.parseColor("#3FB950"))
                }
            }
            .addOnFailureListener { e ->
                runOnUiThread { bandStatusView.text = "开启监听失败: ${e.message}" }
            }
    }

    private fun sendToBand(json: String) {
        val nodeId = connectedNodeId ?: return
        Wearable.getMessageApi(this).sendMessage(nodeId, json.toByteArray(Charsets.UTF_8))
    }

    override fun onDestroy() {
        super.onDestroy()
        val nodeId = connectedNodeId
        if (listenerRegistered && !nodeId.isNullOrBlank()) {
            try {
                Wearable.getMessageApi(this).removeListener(nodeId)
            } catch (_: Exception) {
            }
        }
        commandHandler.shutdown()
        executor.shutdownNow()
    }
}
