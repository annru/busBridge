package com.annru.busbridge

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("bus_bridge", Context.MODE_PRIVATE)

        setContent {
            MaterialTheme {
                var serverUrl by remember {
                    mutableStateOf(prefs.getString("server_url", BusAccessibilityService.DEFAULT_SERVER_URL) ?: BusAccessibilityService.DEFAULT_SERVER_URL)
                }
                var lineKeyword by remember {
                    mutableStateOf(prefs.getString("line_keyword", "706") ?: "706")
                }
                var statusMsg by remember {
                    mutableStateOf(prefs.getString("last_status", "等待百度地图页面触发") ?: "等待百度地图页面触发")
                }
                val lastAt = prefs.getLong("last_report_at", 0L)
                val timeStr = if (lastAt > 0) {
                    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(lastAt))
                } else "暂无"

                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("🚌 公交助手（百度地图同步）", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "开启无障碍权限后，仅在工作日 07:00~09:00 期间运行；打开百度地图 706 路实时公交页面会自动同步到电脑端仪表盘。",
                            style = MaterialTheme.typography.bodySmall
                        )

                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it },
                            label = { Text("电脑端 HomeServer 地址") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = lineKeyword,
                            onValueChange = { lineKeyword = it },
                            label = { Text("匹配线路关键词（如 706）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = {
                                prefs.edit()
                                    .putString("server_url", serverUrl.trim())
                                    .putString("line_keyword", lineKeyword.trim())
                                    .apply()
                                statusMsg = "配置已保存"
                            }) {
                                Text("保存配置")
                            }

                            OutlinedButton(onClick = {
                                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }) {
                                Text("去开启无障碍")
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = {
                                val launch = packageManager.getLaunchIntentForPackage("com.baidu.BaiduMap")
                                if (launch != null) {
                                    startActivity(launch)
                                } else {
                                    statusMsg = "未检测到百度地图"
                                }
                            }) {
                                Text("打开百度地图")
                            }

                            OutlinedButton(onClick = {
                                val url = serverUrl.trim().trimEnd('/')
                                executor.execute {
                                    val ok = BusAccessibilityService.postBusReport(
                                        url,
                                        BusAccessibilityService.ParsedBus(8, 20, 4, 9),
                                        "手机测试上报 8分钟 / 20分钟"
                                    )
                                    runOnUiThread {
                                        statusMsg = if (ok) "测试上报成功（8分钟）" else "测试上报失败，请检查网络"
                                    }
                                }
                            }) {
                                Text("测试上报(8分)")
                            }
                        }

                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("最近状态：$statusMsg", style = MaterialTheme.typography.bodyMedium)
                                Text("最近上报时间：$timeStr", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
