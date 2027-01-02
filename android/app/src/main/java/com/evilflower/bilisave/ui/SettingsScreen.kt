package com.evilflower.bilisave.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.evilflower.bilisave.AppState
import com.evilflower.bilisave.PickerData
import com.evilflower.bilisave.PickerOption
import com.evilflower.bilisave.data.codecName
import com.evilflower.bilisave.data.fmtVer
import com.evilflower.bilisave.data.fullQnName
import com.evilflower.bilisave.data.modeName
import com.evilflower.bilisave.ui.theme.BiliIcons
import com.evilflower.bilisave.ui.theme.LocalBiliPalette

@Composable
fun SettingsScreen(state: AppState, modifier: Modifier = Modifier) {
    val p = LocalBiliPalette.current
    val c = state.cfg
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 78.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // ---------- 下载 ----------
        item {
            BiliCard {
                CardTitle("下载")
                SettingRow("默认清晰度", "取不到时会自动降级") {
                    SoftButton(fullQnName(c.qn) + " ›", onClick = {
                        state.picker = PickerData(
                            title = "默认清晰度",
                            options = (listOf(0) + AppState.QN_ORDER).map { q -> PickerOption(q.toString(), fullQnName(q)) },
                            selected = c.qn.toString(),
                            hint = "「自动」会按当前账号权限取可选的最高清晰度；未登录时最高通常只有 480P。",
                            onPick = { v -> state.setQn(v.toIntOrNull() ?: 0) },
                        )
                    })
                }
                DividerLine()
                SettingRow("视频编码", "H.264 兼容性最好；H.265 / AV1 更省体积") {
                    SoftButton(codecName(c.codec) + " ›", onClick = {
                        state.picker = PickerData(
                            title = "视频编码",
                            options = listOf(
                                PickerOption("auto", "自动（优先 H.264）", "默认；该清晰度没有 H.264 时自动选 AV1 / H.265"),
                                PickerOption("avc", "H.264 / AVC", "兼容性最好，所有播放器都能放"),
                                PickerOption("hevc", "H.265 / HEVC", "更省体积；部分旧设备和浏览器无法解码播放"),
                                PickerOption("av1", "AV1", "同清晰度体积更小，老设备可能不支持"),
                            ),
                            selected = c.codec,
                            hint = "所选编码在该清晰度没有对应流时，会自动回退到其它可用编码（H.264 → AV1 → H.265）。H.265 / AV1 更省体积，但部分旧设备或播放器可能无法解码，日常建议保持自动或 H.264。",
                            onPick = { v -> state.setCodec(v) },
                        )
                    })
                }
                DividerLine()
                SettingRow("默认下载内容", "仅视频不下载音轨、不合并，更快") {
                    SoftButton(modeName(c.mode) + " ›", onClick = {
                        state.picker = PickerData(
                            title = "默认下载内容",
                            options = listOf(
                                PickerOption("both", "视频+音频", "下载视频和音频并合并（默认）"),
                                PickerOption("video", "仅视频", "只保存视频流 .mp4（无声音、不合并，更快）"),
                                PickerOption("audio", "仅音频（m4a）", "只保存音轨 .m4a"),
                            ),
                            selected = c.mode,
                            hint = "这里设的是每次解析后的默认值；解析页的「下载内容」还能临时切换。",
                            onPick = { v -> state.updateCfg { it.copy(mode = v) } },
                        )
                    })
                }
                DividerLine()
                SettingRow("单任务线程数", "多线程分段加速") {
                    Stepper(c.threads, 1, 16) { v -> state.updateCfg { it.copy(threads = v) } }
                }
                DividerLine()
                SettingRow("同时下载数") {
                    Stepper(c.maxTask, 1, 4) { v -> state.updateCfg { it.copy(maxTask = v) } }
                }
                DividerLine()
                SettingRow(
                    "保存目录",
                    when {
                        c.customTreeUri.isNotEmpty() -> "自定义：${state.currentDirDisplay}"
                        c.autoSave -> "默认：Download/bili-saver（相册和文件管理器可见）"
                        else -> "应用私有目录：Android/data/…/bili-saver"
                    },
                    modifier = Modifier.tap { state.openDirSelector() },
                ) {
                    SoftButton(state.shortDirButtonLabel + " ›", onClick = { state.openDirSelector() })
                }
                DividerLine()
                SettingRow(
                    "自定义下载",
                    "任意 http/https 直链，通用下载器",
                    modifier = Modifier.tap { state.openCustom() },
                ) {
                    SoftButton("打开 ›", onClick = { state.openCustom() })
                }
            }
        }

        // ---------- 账号 ----------
        item {
            BiliCard {
                CardTitle("账号", if (state.isLogin) "已登录" else "未登录")
                if (!state.isLogin) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PrimaryButton("一键登录", onClick = { state.openLogin() }, modifier = Modifier.weight(1f), height = 48.dp)
                        SoftButton("扫码登录", onClick = { state.openQrLogin() }, modifier = Modifier.weight(1f), small = false)
                    }
                    Text(
                        "一键登录：打开 B 站官方登录页（手机号 / 短信 / 密码），登录完自动回填。\n" +
                            "扫码登录：只显示二维码，用 B 站 App 扫，扫完自动登录。",
                        fontSize = 11.5.sp, lineHeight = 17.sp, color = p.textTertiary, modifier = Modifier.padding(top = 10.dp),
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AvatarImage(state.faceLocal, state.face, 52.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(state.uname.ifEmpty { "B 站用户" }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                            Text("已登录 · 可下载高清晰度", fontSize = 12.sp, color = p.textSecondary, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SoftButton("刷新信息", onClick = { state.refreshUser() }, modifier = Modifier.weight(1f), small = false)
                        SoftButton("退出登录", onClick = { state.askLogout() }, modifier = Modifier.weight(1f), danger = true, small = false)
                    }
                }
            }
        }

        // ---------- 检查更新 ----------
        item {
            BiliCard {
                CardTitle("检查更新", state.updTip)
                Text(state.updState, fontSize = 12.5.sp, lineHeight = 19.sp, color = p.textSecondary)
                if (state.updSource.isNotEmpty()) {
                    Text("来源：" + state.updSource, fontSize = 11.sp, color = p.textTertiary, modifier = Modifier.padding(top = 3.dp))
                }
                Spacer(Modifier.height(12.dp))
                SoftButton(
                    if (state.updChecking) "正在检查…" else "检查更新",
                    onClick = { state.checkUpdate(false) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.updChecking,
                    small = false,
                )
                Spacer(Modifier.height(6.dp))
                DividerLine()
                SettingRow(
                    "不再自动检查更新",
                    "仍可点击「检查更新」手动检查",
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    BiliSwitch(c.updNoAuto, onChange = { v ->
                        state.setUpdatePrefs(v, c.updNoMinor)
                        state.resetUpdateStatusText()
                    })
                }
                Column(Modifier.padding(start = 14.dp).alphaIf(c.updNoAuto)) {
                    SettingRow(
                        "仅不再接收小版本更新",
                        "仅跳过小版本号（末位）增加更新；中版本 / 大版本更新照常提示",
                        titleSize = 13.5f,
                    ) {
                        BiliSwitch(c.updNoMinor, enabled = c.updNoAuto, onChange = { v ->
                            if (c.updNoAuto) {
                                state.setUpdatePrefs(c.updNoAuto, v)
                                state.resetUpdateStatusText()
                            }
                        })
                    }
                }
            }
        }

        // ---------- 关于 ----------
        item {
            BiliCard(modifier = Modifier.tap { state.openAbout() }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIconBadge(46.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("关于 bili-saver", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                        Text(
                            (if (state.version.isNotEmpty()) fmtVer(state.version) + " · " else "") + "更新日志 · 版权声明",
                            fontSize = 12.sp, color = p.textSecondary, modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                    Icon(BiliIcons.ChevronRight, contentDescription = null, tint = Color(0xFFC9CBD0), modifier = Modifier.size(20.dp))
                }
            }
        }

        // ---------- 日志与反馈 ----------
        item {
            BiliCard {
                CardTitle("日志与反馈", "排障用")
                Text(
                    "遇到解析失败、下载异常或界面问题时，导出最近 24 小时的应用运行日志（自动打包为 zip），附在 GitHub Issue 里帮助定位。",
                    fontSize = 12.sp, lineHeight = 18.sp, color = p.textSecondary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "隐私声明：导出内容不含 Cookie / SESSDATA / 登录凭据、账号昵称与头像、视频标题与文件名、接口链接参数；日志写入与导出前均自动脱敏，仅包含应用版本、设备型号、系统版本与运行日志。",
                    fontSize = 12.sp, lineHeight = 18.sp, color = p.textSecondary,
                )
                Spacer(Modifier.height(12.dp))
                PrimaryButton(
                    if (state.logExporting) "正在打包…" else "导出最近一天的日志（ZIP）",
                    onClick = { state.exportLogs() },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.logExporting,
                    loading = state.logExporting,
                )
                state.logResult?.let { res ->
                    Text(
                        res,
                        fontSize = 12.sp, lineHeight = 18.sp,
                        color = if (state.logResultError) p.danger else p.textSecondary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (state.logResultError) Color(0xFFFFF0F2) else p.surfaceSunken)
                            .padding(10.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text("导出位置：Download/bili-saver/logs/", fontSize = 12.sp, color = p.textSecondary)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    Text("反馈入口：", fontSize = 12.sp, color = p.textSecondary)
                    GhostButton("GitHub Issues", onClick = {
                        state.openUrl("https://github.com/evil-flower/bili-saver/issues/new?template=bug_report.yml")
                    })
                }
                Text("（选「🐛 缺陷反馈」，把 zip 拖进「诊断日志」一栏）", fontSize = 11.5.sp, lineHeight = 17.sp,
                    color = p.textTertiary, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

/** 功能启用时正常显示，未启用时置灰（0.42 透明度） */
private fun Modifier.alphaIf(enabled: Boolean): Modifier {
    return if (enabled) this else this.then(Modifier.alpha(0.42f))
}

/** 自绘应用图标：粉色渐变圆角方块 + 白色下载箭头（与关于页大图标 / 启动图一致）。 */
@Composable
fun AppIconBadge(size: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.23f))
            .background(Brush.linearGradient(listOf(Color(0xFFFF9DBC), Color(0xFFE94E7C))))
            .border(1.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(size * 0.23f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(BiliIcons.Download, contentDescription = null, tint = Color.White,
            modifier = Modifier.size(size * 0.58f))
    }
}
