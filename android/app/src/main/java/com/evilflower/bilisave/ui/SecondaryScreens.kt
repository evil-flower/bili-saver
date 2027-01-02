package com.evilflower.bilisave.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.evilflower.bilisave.AppState
import com.evilflower.bilisave.data.MineItem
import com.evilflower.bilisave.data.fmtVer
import com.evilflower.bilisave.data.hms
import com.evilflower.bilisave.data.wans
import com.evilflower.bilisave.ui.glass.GlassBar
import com.evilflower.bilisave.ui.glass.rememberGlassBackdropState
import com.evilflower.bilisave.ui.theme.BiliIcons
import com.evilflower.bilisave.ui.theme.LocalBiliPalette
import com.evilflower.bilisave.ui.theme.biliPageBackground

@Composable
fun SubTopBar(
    title: String,
    backLabel: String,
    onBack: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    val p = LocalBiliPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .height(54.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(84.dp), contentAlignment = Alignment.CenterStart) {
            Text(backLabel, color = p.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).tap(onBack).padding(horizontal = 6.dp, vertical = 8.dp))
        }
        Text(title, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f))
        Box(Modifier.width(84.dp), contentAlignment = Alignment.CenterEnd) { trailing() }
    }
}

// =================================================================== 关于

@Composable
fun AboutScreen(state: AppState, modifier: Modifier = Modifier) {
    val p = LocalBiliPalette.current
    val ctx = LocalContext.current
    val devAvatar = remember {
        try {
            ctx.assets.open("gh-avatar.png").use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
        } catch (e: Exception) { null }
    }
    Column(modifier.fillMaxSize().biliPageBackground(p).tap { }) {
        SubTopBar("关于", "‹ 返回", onBack = { state.closePage() })
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // hero
            BiliCard(padding = 20.dp) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    AppIconBadge(76.dp)
                    Text("bili-saver", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = p.textPrimary, modifier = Modifier.padding(top = 12.dp))
                    val ver = (if (state.version.isNotEmpty()) fmtVer(state.version) else "") +
                        (if (state.versionCode > 0) " (${state.versionCode})" else "")
                    if (ver.isNotEmpty()) Text(ver, fontSize = 12.sp, color = p.textTertiary, modifier = Modifier.padding(top = 5.dp))
                    Text("独立开源安卓 B 站下载器 · 非官方", fontSize = 12.sp, color = p.textSecondary, modifier = Modifier.padding(top = 8.dp))
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                .tap { state.openUrl("https://github.com/evil-flower") }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (devAvatar != null) {
                                Image(devAvatar, contentDescription = null, modifier = Modifier.size(22.dp).clip(CircleShape))
                            } else {
                                Box(Modifier.size(22.dp).clip(CircleShape).background(p.accent.copy(alpha = 0.25f)))
                            }
                            Spacer(Modifier.width(7.dp))
                            Text("evil-flower", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = p.textSecondary)
                        }
                        Box(Modifier.width(1.dp).height(18.dp).background(p.divider))
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                .tap { state.openUrl("https://github.com/evil-flower/bili-saver") }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(BiliIcons.GitHub, contentDescription = null, tint = p.textSecondary, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(7.dp))
                            Text("GitHub", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = p.textSecondary)
                        }
                    }
                }
            }
            // 版权与声明
            BiliCard {
                CardTitle("版权与声明")
                LegalParagraph("bili-saver 是一款独立开发的开源安卓应用，用于解析并下载哔哩哔哩平台的公开视频，方便个人离线观看与备份。")
                LegalParagraph("本软件与哔哩哔哩（Bilibili）官方无任何关联，属于第三方非官方工具。")
                Box(
                    Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(0.dp, 8.dp, 8.dp, 0.dp))
                        .background(Color(0xFFFFF6F0)).padding(10.dp),
                ) {
                    Row {
                        Box(Modifier.width(3.dp).height(34.dp).background(Color(0xFFFF9760)))
                        Spacer(Modifier.width(8.dp))
                        Text("请遵守平台用户协议与相关法律法规，不要传播未经授权的下载内容；视频版权归原作者与平台所有。",
                            fontSize = 12.5.sp, lineHeight = 19.sp, color = Color(0xFF8A4B22))
                    }
                }
                LegalParagraph("本软件仅提供下载工具，不存储、不传播任何视频；所有下载内容请在 24 小时内删除，长期观看请前往官方渠道。")
                LegalParagraph("本项目以 MIT 协议开源。")
                Row {
                    Text("开源地址：", fontSize = 12.5.sp, color = p.textSecondary)
                    Text("https://github.com/evil-flower/bili-saver", fontSize = 12.5.sp, color = p.info,
                        modifier = Modifier.tap { state.openUrl("https://github.com/evil-flower/bili-saver") },
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // 更新日志
            BiliCard {
                CardTitle("更新日志", state.version.let { if (it.isNotEmpty()) fmtVer(it) else "" })
                CHANGELOG.forEachIndexed { index, e ->
                    val isCur = e.v == state.version
                    val dim = index > 0 && !isCur
                    if (index > 0) DividerLine()
                    Column(Modifier.padding(vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("v${e.v}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                color = if (dim) p.textTertiary else p.textPrimary)
                            if (isCur) {
                                Spacer(Modifier.width(7.dp))
                                StatusTag("当前", p.accent, p.accent.copy(alpha = 0.12f))
                            }
                            Spacer(Modifier.weight(1f))
                            Text(e.d, fontSize = 11.sp, color = p.textTertiary)
                        }
                        Column(Modifier.padding(top = 7.dp)) {
                            e.items.forEach { item ->
                                Row(Modifier.padding(bottom = 4.dp)) {
                                    Text("·", fontSize = 12.5.sp, lineHeight = 19.sp, color = if (dim) p.textTertiary else p.textSecondary,
                                        modifier = Modifier.width(10.dp))
                                    Text(item, fontSize = 12.5.sp, lineHeight = 19.sp,
                                        color = if (dim) p.textTertiary else p.textSecondary, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegalParagraph(text: String) {
    Text(text, fontSize = 12.5.sp, lineHeight = 20.sp, color = Color(0xFF3D3F43), modifier = Modifier.padding(bottom = 10.dp))
}

// =================================================================== 我的内容

@Composable
fun MineScreen(state: AppState, modifier: Modifier = Modifier) {
    val p = LocalBiliPalette.current
    val backdrop = rememberGlassBackdropState()
    val backLabel = if (state.mineKind == "fav" && state.mineView == "items") "‹ 收藏夹" else "‹ 返回"
    val inList = state.mineView == "list" || state.mineView == "items"
    val liveCount = state.mineItems.count { !it.dead }
    val allOn = liveCount > 0 && state.mineItems.filter { !it.dead }.all { it.key in state.mineSel }
    Box(modifier.fillMaxSize().biliPageBackground(p).tap { }) {
        Column(Modifier.fillMaxSize()) {
            SubTopBar(state.mineTitle, backLabel, onBack = { state.closePage() }) {
                if (inList && liveCount > 0) {
                    Text(if (allOn) "取消" else "全选", color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).tap { state.mineSelectAll() }.padding(horizontal = 8.dp, vertical = 8.dp))
                }
            }
            when {
                state.mineLoading && state.mineItems.isEmpty() && state.mineFolders.isEmpty() -> CenterLoading("正在加载…")
                state.mineError.isNotEmpty() && state.mineItems.isEmpty() && state.mineFolders.isEmpty() -> CenterMessage(state.mineError, true, onRetry = { state.mineRetry() })
                state.mineView == "folders" -> FolderList(state)
                else -> MineItemList(state, Modifier.fillMaxSize().weight(1f))
            }
        }
        if (inList && !state.mineLoading && state.mineError.isEmpty() && (state.mineItems.isNotEmpty() || state.mineKind == "later")) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
            ) {
                val count = state.mineSel.size
                GlassBar(backdrop, Modifier.fillMaxWidth().height(60.dp), radius = 28.dp) {
                    Row(Modifier.fillMaxSize().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("已选 $count 项", fontSize = 13.sp, color = p.textSecondary, modifier = Modifier.weight(1f).padding(start = 10.dp))
                        PrimaryButton(
                            "开始下载",
                            onClick = { state.mineStart() },
                            enabled = count > 0,
                            modifier = Modifier.width(130.dp),
                            height = 44.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CenterLoading(text: String) {
    val p = LocalBiliPalette.current
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        Text(text, fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable
private fun CenterMessage(text: String, error: Boolean, onRetry: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val p = LocalBiliPalette.current
    Column(modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, fontSize = 13.5.sp, lineHeight = 20.sp, color = if (error) p.danger else p.textTertiary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (onRetry != null) {
            Spacer(Modifier.height(12.dp))
            SoftButton("重试", onClick = onRetry)
        }
    }
}

@Composable
private fun FolderList(state: AppState) {
    val p = LocalBiliPalette.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
    ) {
        if (state.mineFolders.isEmpty()) {
            item { CenterMessage("还没有收藏夹", false) }
        } else {
            item {
                BiliCard(padding = 8.dp) {
                    state.mineFolders.forEachIndexed { i, f ->
                        if (i > 0) DividerLine(Modifier.padding(horizontal = 12.dp))
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).tap { state.openFolder(f) }
                                .padding(horizontal = 10.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(p.accent.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
                                Icon(BiliIcons.Folder, contentDescription = null, tint = p.accent, modifier = Modifier.size(21.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(f.title, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = p.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${f.count} 个视频", fontSize = 12.sp, color = p.textSecondary, modifier = Modifier.padding(top = 3.dp))
                            }
                            Icon(BiliIcons.ChevronRight, contentDescription = null, tint = Color(0xFFC9CBD0), modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}

private fun progressTextOf(it: MineItem): String {
    if (it.progress <= 0 || it.dur <= 0) return ""
    val pct = (it.progress * 100 / it.dur).toInt()
    return when {
        pct >= 96 -> "已看完"
        pct <= 0 -> ""
        else -> "看到 $pct%"
    }
}

@Composable
private fun MineItemList(state: AppState, modifier: Modifier = Modifier) {
    val p = LocalBiliPalette.current
    val listState = rememberLazyListState()
    val shouldLoadMore by remember {
        derivedStateOf {
            // 列表所有行都在同一个 item 里：只有滚动到底部、页脚进入视口时才触发加载更多（首屏不自动加载）
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            info.totalItemsCount > 0 && last != null && last.index >= info.totalItemsCount - 1 &&
                last.offset + last.size <= info.viewportEndOffset + 150
        }
    }
    LaunchedEffect(shouldLoadMore) { if (shouldLoadMore) state.mineLoadMore() }
    // 切换收藏夹 / 列表时回到顶部
    LaunchedEffect(state.mineKind, state.mineView, state.mineFolderId) {
        if (state.mineItems.isNotEmpty()) listState.scrollToItem(0)
    }
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 108.dp),
    ) {
        if (state.mineKind == "fav" && state.mineView == "items") {
            item {
                Text(
                    (state.mineFolderTitle.ifEmpty { "收藏夹" }) + " · 共 " + (state.mineTotal ?: state.mineItems.size) + " 个视频",
                    fontSize = 12.5.sp, color = p.textTertiary, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                )
            }
        }
        if (state.mineItems.isEmpty() && !state.mineLoading && state.mineError.isEmpty()) {
            item {
                val emptyText = when (state.mineKind) {
                    "later" -> "稍后再看是空的\n在 B 站里把想看的视频加进来吧"
                    "hist" -> "还没有观看历史"
                    else -> "这个收藏夹还是空的"
                }
                CenterMessage(emptyText, false)
            }
        }
        if (state.mineItems.isNotEmpty()) {
            item {
                BiliCard(padding = 6.dp) {
                    state.mineItems.forEachIndexed { i, it ->
                        if (i > 0) DividerLine(Modifier.padding(horizontal = 8.dp))
                        MineRow(state, it)
                    }
                }
            }
        }
        if (state.mineItems.isNotEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
                    when {
                        state.mineHasMore && state.mineMoreError -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("加载失败 ", fontSize = 12.sp, color = p.danger)
                            GhostButton("重试", onClick = { state.mineLoadMore() })
                        }
                        state.mineHasMore -> Text("上滑加载更多", fontSize = 12.sp, color = p.textTertiary)
                        else -> Text("— 没有更多了 —", fontSize = 12.sp, color = p.textTertiary)
                    }
                }
            }
        }
    }
}

@Composable
private fun MineRow(state: AppState, it: MineItem) {
    val p = LocalBiliPalette.current
    val on = it.key in state.mineSel
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .tap { state.toggleMineSel(it) }
            .padding(horizontal = 8.dp, vertical = 9.dp)
            .alpha(if (it.dead) 0.45f else 1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckCircle(on)
        Spacer(Modifier.width(9.dp))
        Box {
            CoverImage(it.cover, Modifier.width(96.dp).height(58.dp), radius = 10.dp)
            if (it.dur > 0) {
                Text(
                    hms(it.dur), fontSize = 9.5.sp, color = Color.White, fontWeight = FontWeight.Medium,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).clip(RoundedCornerShape(4.dp))
                        .background(Color(0x99000000)).padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(it.title, fontSize = 13.5.sp, lineHeight = 19.sp, color = p.textPrimary, fontWeight = FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            val parts = mutableListOf<String>()
            if (it.owner.isNotEmpty()) parts.add(it.owner)
            if (it.play > 0) parts.add(wans(it.play) + "播放")
            if (it.page > 1) parts.add("${it.page}P")
            progressTextOf(it).let { if (it.isNotEmpty()) parts.add(it) }
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (it.dead) {
                    StatusTag("已失效", p.textTertiary, p.surfaceSunken); Spacer(Modifier.width(6.dp))
                }
                if (it.kind == "pgc") {
                    StatusTag("番剧", p.accent, p.accent.copy(alpha = 0.10f)); Spacer(Modifier.width(6.dp))
                }
                Text(parts.joinToString(" · "), fontSize = 11.sp, color = p.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// =================================================================== 自定义下载

@Composable
fun CustomDlScreen(state: AppState, modifier: Modifier = Modifier) {
    val p = LocalBiliPalette.current
    Column(modifier.fillMaxSize().biliPageBackground(p).tap { }) {
        SubTopBar("自定义下载", "‹ 返回", onBack = { state.closePage() })
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BiliCard {
                CardTitle("下载链接", "http / https 直链")
                BiliTextField(state.cdlUrl, { state.cdlUrl = it }, "粘贴文件直链，如 https://…/file.zip", maxLength = 2048)
                Spacer(Modifier.height(10.dp))
                BiliTextField(state.cdlName, { state.cdlName = it }, "文件名（可选，留空按链接自动取名）", maxLength = 120)
                Spacer(Modifier.height(6.dp))
                SettingRow(
                    title = "保存位置",
                    subtitle = state.currentDirDisplay,
                    modifier = Modifier.tap { state.openDirSelector() },
                ) {
                    SoftButton("更换 ›", onClick = { state.openDirSelector() })
                }
                Text(
                    "支持任意 http/https 文件直链：多线程分段、断点续传、后台通知下载；完成后保存在 ${state.currentDirDisplay}，可在「下载」页打开、分享或删除。",
                    fontSize = 11.5.sp, lineHeight = 17.sp, color = p.textTertiary, modifier = Modifier.padding(top = 6.dp),
                )
                Spacer(Modifier.height(12.dp))
                PrimaryButton(
                    "开始下载",
                    onClick = { state.startCustomDownload() },
                    enabled = !state.cdlBusy && state.cdlUrl.trim().isNotEmpty(),
                    loading = state.cdlBusy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            BiliCard {
                CardTitle("说明")
                Text("· 文件名留空时按链接路径取名，服务器不提供名字时用 download\n· B 站视频、番剧请用「解析」页，可下载高清晰度并合并音视频\n· 取消或失败的任务点「重试」会从断点继续",
                    fontSize = 12.5.sp, lineHeight = 20.sp, color = p.textSecondary)
            }
        }
    }
}
