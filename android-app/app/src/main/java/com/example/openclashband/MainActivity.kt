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
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * 极简深色配置与联调界面（无第三方 UI 库依赖，保证 GitHub Actions 稳定秒出 APK）：
 * 1. 配置并保存 OpenClash 地址（默认 http://192.168.1.156:9090）与可选 Secret
 * 2. 点击按钮即可验证手机与 iStoreOS OpenClash API 是否连通
 * 3. 放入小米 Interconnect .aar 后，可通过 BandCommandHandler 对接手环端指令
 */
class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var urlInput: EditText
    private lateinit var secretInput: EditText
    private lateinit var logView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("openclash_bridge", Context.MODE_PRIVATE)
        val savedUrl = prefs.getString("base_url", "http://192.168.1.156:9090") ?: "http://192.168.1.156:9090"
        val savedSecret = prefs.getString("secret", "") ?: ""

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1117"))
            setPadding(48, 84, 48, 48)
        }

        val title = TextView(this).apply {
            text = "OpenClash × 小米手环11 桥接"
            textSize = 20f
            setTextColor(Color.parseColor("#F0F6FC"))
            setPadding(0, 0, 0, 24)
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
            setPadding(0, 24, 0, 0)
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
            text = "保存并测试连接 / 拉取节点"
            setBackgroundColor(Color.parseColor("#1F6FEB"))
            setTextColor(Color.WHITE)
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 32
                bottomMargin = 24
            }
            layoutParams = lp
            setOnClickListener { testConnection() }
        }

        logView = TextView(this).apply {
            text = "等待测试连接...\n提示：确保手机与 iStoreOS 在同一局域网下。"
            textSize = 13f
            setTextColor(Color.parseColor("#C9D1D9"))
            setBackgroundColor(Color.parseColor("#161B22"))
            setPadding(24, 24, 24, 24)
        }

        val scroll = ScrollView(this).apply {
            addView(logView)
        }

        root.addView(title)
        root.addView(urlLabel)
        root.addView(urlInput)
        root.addView(secretLabel)
        root.addView(secretInput)
        root.addView(testBtn)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        setContentView(root)
    }

    private fun testConnection() {
        val url = urlInput.text.toString().trim()
        val secret = secretInput.text.toString().trim()

        getSharedPreferences("openclash_bridge", Context.MODE_PRIVATE).edit()
            .putString("base_url", url)
            .putString("secret", secret)
            .apply()

        logView.text = "正在连接 $url ..."

        executor.execute {
            val api = OpenClashApiClient(baseUrl = url, secret = secret)
            val resultJson = try {
                api.fetchCompactProxiesJson()
            } catch (e: Exception) {
                JSONObject().put("type", "error").put("message", e.message ?: "连接失败").toString()
            }

            val formatted = try {
                val obj = JSONObject(resultJson)
                if (obj.optString("type") == "proxies") {
                    val groups = obj.getJSONArray("groups")
                    buildString {
                        appendLine("连接成功！共读取到 ${groups.length()} 个策略组：")
                        for (i in 0 until groups.length()) {
                            val g = groups.getJSONObject(i)
                            val nodes = g.getJSONArray("nodes")
                            appendLine("• ${g.optString("name")} (${g.optString("type")}) -> 当前: ${g.optString("now")} [共 ${nodes.length()} 节点]")
                        }
                    }
                } else {
                    "请求失败：${obj.optString("message")}"
                }
            } catch (_: Exception) {
                resultJson
            }

            runOnUiThread {
                logView.text = formatted
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdownNow()
    }
}
