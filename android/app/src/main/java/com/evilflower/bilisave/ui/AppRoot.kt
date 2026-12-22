package com.evilflower.bilisave.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.evilflower.bilisave.AppState
import com.evilflower.bilisave.SubPage
import com.evilflower.bilisave.data.fmtVer
import com.evilflower.bilisave.ui.glass.DockTab
import com.evilflower.bilisave.ui.glass.GlassBackdropState
import com.evilflower.bilisave.ui.glass.GlassBar
import com.evilflower.bilisave.ui.glass.GlassDock
import com.evilflower.bilisave.ui.glass.glassSource
import com.evilflower.bilisave.ui.glass.rememberGlassBackdropState
import com.evilflower.bilisave.ui.theme.BiliIcons
import com.evilflower.bilisave.ui.theme.LocalBiliPalette
import com.evilflower.bilisave.ui.theme.biliPageBackground

private val TAB_INDEX = mapOf("parse" to 0, "tasks" to 1, "setting" to 2)

@Composable
fun AppRoot(state: AppState, onReady: () -> Unit = {}) {
    val p = LocalBiliPalette.current
    val backdrop = rememberGlassBackdropState()
    LaunchedEffect(Unit) {
        state.start()
        withFrameNanos { }
        onReady()
    }
    val tabs = listOf(
        DockTab("parse", "解析", BiliIcons.Link),
        DockTab("tasks", "下载", BiliIcons.Download, badge = state.runningCount),
        DockTab("setting", "设置", BiliIcons.Settings),
    )
    Box(Modifier.fillMaxSize().biliPageBackground(p)) {
        // 1) 被玻璃采样的页面层
        Box(Modifier.fillMaxSize().glassSource(backdrop)) {
            AnimatedContent(
                targetState = state.tab,
                transitionSpec = {
                    // 与 BiliNext AppRoot.kt 的 AnimatedContent 完全一致：
                    // 入页 slideInHorizontally(tween(330)) { it } + fadeIn(tween(140))
                    // 出页 slideOutHorizontally(tween(280)) { -it / 12 } + fadeOut(tween(150))
                    val fwd = (TAB_INDEX[targetState] ?: 0) >= (TAB_INDEX[initialState] ?: 0)
                    if (fwd) {
                        (slideInHorizontally(tween(330)) { it } + fadeIn(tween(140))) togetherWith
                            (slideOutHorizontally(tween(280)) { -it / 12 } + fadeOut(tween(150)))
                    } else {
                        (slideInHorizontally(tween(330)) { -it } + fadeIn(tween(140))) togetherWith
                            (slideOutHorizontally(tween(280)) { it / 12 } + fadeOut(tween(150)))
                    }
                },
                label = "tabNavigation",
                modifier = Modifier.fillMaxSize(),
            ) { tab ->
                when (tab) {
                    "parse" -> ParseScreen(state)
                    "tasks" -> TasksScreen(state)
                    else -> SettingsScreen(state)
                }
            }
        }

        // 2) 顶栏（玻璃）
        GlassTopBar(state, backdrop, Modifier.align(Alignment.TopCenter))
        // 3) 解析页底部操作条
        if (state.tab == "parse" && state.parsed != null) {
            ParseActionBar(state, backdrop, Modifier.align(Alignment.BottomCenter))
        }
        // 4) 底部液态玻璃导航（Backdrop 真折射透镜）
        GlassDock(
            state = backdrop,
            tabs = tabs,
            selectedId = state.tab,
            onSelect = { state.goTab(it) },
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        // 5) 二级页面（覆盖在主界面之上，过渡参数取自 BiliNext AppRoot 根导航）
        AnimatedContent(
            targetState = state.page,
            transitionSpec = {
                val forward = targetState != SubPage.None && initialState == SubPage.None
                if (forward) {
                    (slideInHorizontally(tween(340)) { it } + fadeIn(tween(200, delayMillis = 60))) togetherWith
                        (slideOutHorizontally(tween(300)) { -it / 5 } + fadeOut(tween(180)))
                } else {
                    (slideInHorizontally(tween(340)) { -it / 5 } + fadeIn(tween(200))) togetherWith
                        (slideOutHorizontally(tween(300)) { it } + fadeOut(tween(180)))
                }
            },
            label = "rootNavigation",
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            when (page) {
                SubPage.About -> AboutScreen(state)
                is SubPage.Mine -> MineScreen(state)
                SubPage.CustomDl -> CustomDlScreen(state)
                SubPage.None -> Box(Modifier.fillMaxSize())
            }
        }

        // 6) 弹层 / 弹窗 / toast
        ToastHost(state)
        state.picker?.let { data -> PickerDialog(data) { state.picker = null } }
        state.confirm?.let { data -> ConfirmDialog(state, data) }
        state.updDialog?.let { info -> UpdateDialog(state, info) }
        state.clipAsk?.let { link -> ClipboardDialog(state, link) }
    }
}

@Composable
private fun GlassTopBar(state: AppState, backdrop: GlassBackdropState, modifier: Modifier = Modifier) {
    val p = LocalBiliPalette.current
    Box(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        GlassBar(backdrop, Modifier.fillMaxWidth().height(52.dp), radius = 26.dp) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.weight(1f))
                Text(
                    buildAnnotatedString {
                        append("bili-saver ")
                        withStyle(SpanStyle(color = p.accent)) { append("下载器") }
                    },
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary,
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    if (state.version.isNotEmpty()) {
                        Text(
                            fmtVer(state.version),
                            fontSize = 11.sp, color = p.textSecondary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.White.copy(alpha = 0.5f))
                                .border(1.dp, p.divider.copy(alpha = 0.8f), RoundedCornerShape(20.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ParseActionBar(state: AppState, backdrop: GlassBackdropState, modifier: Modifier = Modifier) {
    val p = LocalBiliPalette.current
    val count = state.selKeys.size
    val total = state.selTotalBytes()
    Box(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 88.dp),
    ) {
        GlassBar(backdrop, Modifier.fillMaxWidth().height(60.dp), radius = 28.dp) {
            Row(
                Modifier.fillMaxSize().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text("已选 $count 项", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = p.textPrimary)
                    if (count > 0 && total > 0) {
                        Text("约 " + com.evilflower.bilisave.data.fmtSz(total), fontSize = 11.5.sp, color = p.textSecondary,
                            modifier = Modifier.padding(top = 2.dp))
                    }
                }
                PrimaryButton(
                    text = if (state.drm) "受 DRM 保护，无法下载" else "开始下载",
                    onClick = { state.startDownload() },
                    enabled = count > 0 && !state.drm,
                    modifier = Modifier.widthIn(min = 118.dp),
                    height = 44.dp,
                )
            }
        }
    }
}
