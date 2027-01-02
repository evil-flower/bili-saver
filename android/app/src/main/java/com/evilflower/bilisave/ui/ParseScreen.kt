package com.evilflower.bilisave.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import com.evilflower.bilisave.AppState
import com.evilflower.bilisave.data.ParseItem
import com.evilflower.bilisave.data.ParseResult
import com.evilflower.bilisave.data.codecName
import com.evilflower.bilisave.data.dur
import com.evilflower.bilisave.data.fmtSz
import com.evilflower.bilisave.data.size
import com.evilflower.bilisave.ui.theme.BiliIcons
import com.evilflower.bilisave.ui.theme.LocalBiliPalette
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ParseScreen(state: AppState, modifier: Modifier = Modifier) {
    val p = LocalBiliPalette.current
    val listState = rememberLazyListState()
    LaunchedEffect(state.parseScrollTopTick) {
        if (state.parseScrollTopTick > 0) listState.scrollToItem(0)
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 78.dp, bottom = 210.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { UrlCard(state) }
        if (state.parsing) {
            item {
                BiliCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("正在解析…", color = p.textSecondary, fontSize = 13.sp)
                    }
                }
            }
        }
        val err = state.parseError
        if (err.isNotEmpty() && !state.parsing) {
            item {
                BiliCard {
                    Text(err, color = p.danger, fontSize = 13.5.sp, lineHeight = 20.sp)
                }
            }
        }
        state.parsed?.let { r ->
            item { FadeUp(0) { ResultInfoCard(r) } }
            item { FadeUp(1) { QualityCard(state) } }
            item { FadeUp(2) { OptionsCard(state) } }
            itemsIndexedGroups(state, r)
        }
        item { AccountCard(state) }
        item { MineCard(state) }
        item { QuoteCard(state) }
    }
}

@Composable
private fun UrlCard(state: AppState) {
    val p = LocalBiliPalette.current
    BiliCard {
        CardTitle("视频链接", "BV号 / av号 / ep / ss / b23.tv")
        Row(verticalAlignment = Alignment.CenterVertically) {
            BiliTextField(
                value = state.urlInput,
                onValueChange = { state.urlInput = it },
                placeholder = "粘贴 B 站视频链接",
                modifier = Modifier.weight(1f),
                maxLength = 2048,
            )
            Spacer(Modifier.width(8.dp))
            PrimaryButton(
                text = if (state.parsing) "解析…" else "解析",
                onClick = { state.doParse(state.urlInput) },
                enabled = !state.parsing,
                loading = state.parsing,
                modifier = Modifier.width(84.dp),
                height = 46.dp,
            )
        }
        Text(
            "支持普通视频、分P、合集、番剧与课程；从 B 站分享后粘贴即可。",
            fontSize = 11.5.sp, lineHeight = 17.sp, color = p.textTertiary, modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@Composable
private fun ResultInfoCard(r: ParseResult) {
    val p = LocalBiliPalette.current
    BiliCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CoverImage(r.cover, Modifier.width(104.dp).height(66.dp), radius = 12.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(r.title, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold,
                    color = p.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(5.dp))
                Text("${r.owner.ifEmpty { "B 站" }} · 共 ${r.count} 项", fontSize = 12.sp, color = p.textSecondary)
            }
        }
    }
}

@Composable
private fun QualityCard(state: AppState) {
    val p = LocalBiliPalette.current
    BiliCard {
        Text("清晰度", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = p.textTertiary)
        Spacer(Modifier.height(9.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.selectQnList().forEach { item ->
                val on = item.qn == state.cfg.qn
                val sz = state.sizeLabel(item.qn)
                val rec = state.sizes[item.qn]
                val bad = rec != null && !rec.loading && !rec.ok
                val chipScale = remember { Animatable(1f) }
                var prevOn by remember { mutableStateOf(false) }
                LaunchedEffect(on) {
                    if (on && !prevOn) {
                        chipScale.snapTo(0.9f)
                        chipScale.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 520f))
                    }
                    prevOn = on
                }
                Column(
                    Modifier
                        .graphicsLayer {
                            scaleX = chipScale.value
                            scaleY = chipScale.value
                        }
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (on) p.accent.copy(alpha = 0.12f) else p.surfaceSunken)
                        .border(1.dp, if (on) p.accent else Color.Transparent, RoundedCornerShape(12.dp))
                        .tap { state.setQn(item.qn) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(item.name, fontSize = 12.5.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (on) p.accent else p.textPrimary, maxLines = 1)
                    if (sz.isNotEmpty()) {
                        Text(sz, fontSize = 10.sp, color = if (bad) p.danger.copy(alpha = 0.8f) else if (on) p.accent.copy(alpha = 0.85f) else p.textTertiary,
                            maxLines = 1, modifier = Modifier.padding(top = 1.dp))
                    }
                }
            }
        }
        if (state.drm) {
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFFFFF0F2))
                    .border(1.dp, Color(0xFFFFBBC6), RoundedCornerShape(14.dp))
                    .padding(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    Modifier.size(22.dp).clip(CircleShape).background(p.danger),
                    contentAlignment = Alignment.Center,
                ) { Text("!", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold) }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("该视频受 B 站 DRM 加密保护，无法直接下载", color = Color(0xFFD81E37), fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold, lineHeight = 20.sp)
                    Text("请使用 B 站官方 App 离线缓存后观看", color = Color(0xFFB4505E), fontSize = 12.sp,
                        modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}

@Composable
private fun OptionsCard(state: AppState) {
    val p = LocalBiliPalette.current
    val c = state.cfg
    val dmOn = state.dmControlsOn
    BiliCard {
        SettingRow(
            title = "保存位置",
            subtitle = state.currentDirDisplay,
            modifier = Modifier.tap { state.openDirSelector() },
        ) {
            SoftButton("更换 ›", onClick = { state.openDirSelector() })
        }
        DividerLine(Modifier.padding(bottom = 12.dp))
        Text("下载内容", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = p.textSecondary)
        Spacer(Modifier.height(7.dp))
        Segmented(
            options = listOf("both" to "视频+音频", "video" to "仅视频", "audio" to "仅音频"),
            selected = state.parseMode,
            onSelect = { state.selectParseMode(it) },
        )
        Spacer(Modifier.height(14.dp))
        Text("视频编码", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = p.textSecondary)
        Spacer(Modifier.height(7.dp))
        Segmented(
            options = listOf("avc" to "H.264", "hevc" to "H.265", "av1" to "AV1"),
            selected = state.effCodecValue,
            onSelect = { state.setCodec(it) },
        )
        Text(
            "H.264 兼容性最好；H.265 / AV1 更省体积，部分旧设备可能不支持",
            fontSize = 11.5.sp, lineHeight = 17.sp, color = p.textTertiary, modifier = Modifier.padding(top = 7.dp, bottom = 6.dp),
        )
        SettingRow(
            title = "同时下载弹幕",
            subtitle = "可保存为 XML 或合成到视频内",
            modifier = Modifier.padding(top = 4.dp),
        ) {
            BiliSwitch(c.danmaku, onChange = { state.updateCfg { it.copy(danmaku = it.danmaku.not()) } })
        }
        DividerLine()
        Column(Modifier.padding(top = 10.dp).then(if (c.danmaku) Modifier else Modifier)) {
            Text("弹幕处理", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                color = if (c.danmaku) p.textSecondary else p.textTertiary.copy(alpha = 0.5f))
            Spacer(Modifier.height(7.dp))
            Segmented(
                options = listOf("xml" to "保存为 XML", "burn" to "合成到视频内"),
                selected = if (c.danmakuMode == "xml") "xml" else "burn",
                onSelect = { m -> state.updateCfg { it.copy(danmakuMode = if (m == "xml") "xml" else "burn") } },
                enabled = c.danmaku,
            )
            Text(
                if (c.danmakuMode != "xml") "把弹幕直接压制进画面（会重新编码为 H.264，耗时更长）"
                else "弹幕单独保存为 .xml 文件，可用播放器外挂加载",
                fontSize = 11.5.sp, lineHeight = 17.sp,
                color = p.textTertiary.copy(alpha = if (c.danmaku) 1f else 0.5f),
                modifier = Modifier.padding(top = 6.dp),
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("弹幕不透明度", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    color = if (dmOn) p.textSecondary else p.textTertiary.copy(alpha = 0.5f), modifier = Modifier.weight(1f))
                Text("${AppState.normOpacity(c.dmOpacity)}%", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    color = if (dmOn) p.accent else p.textTertiary.copy(alpha = 0.5f))
            }
            Slider(
                value = AppState.normOpacity(c.dmOpacity).toFloat(),
                onValueChange = { v -> state.updateCfg { it.copy(dmOpacity = AppState.normOpacity(v.roundToInt())) } },
                valueRange = 10f..100f,
                steps = 17,
                enabled = dmOn,
                colors = SliderDefaults.colors(
                    thumbColor = p.accent,
                    activeTrackColor = p.accent,
                    inactiveTrackColor = p.surfaceSunken,
                    disabledThumbColor = Color(0xFFC9CBD2),
                    disabledActiveTrackColor = Color(0xFFD5D7DB),
                    disabledInactiveTrackColor = p.surfaceSunken,
                ),
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("弹幕显示区域", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    color = if (dmOn) p.textSecondary else p.textTertiary.copy(alpha = 0.5f), modifier = Modifier.weight(1f))
                Text("${AppState.normArea(c.dmArea)}%", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    color = if (dmOn) p.accent else p.textTertiary.copy(alpha = 0.5f))
            }
            Spacer(Modifier.height(7.dp))
            Segmented(
                options = listOf("10" to "10%", "25" to "25%", "50" to "50%", "75" to "75%", "100" to "100%"),
                selected = AppState.normArea(c.dmArea).toString(),
                onSelect = { v -> state.updateCfg { it.copy(dmArea = AppState.normArea(v.toIntOrNull() ?: 50)) } },
                enabled = dmOn,
            )
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.itemsIndexedGroups(state: AppState, r: ParseResult) {
    r.groups.forEachIndexed { gi, g ->
        item(key = "group-$gi") {
            val p = LocalBiliPalette.current
            val keys = g.items.map { it.key }
            val allOn = keys.isNotEmpty() && keys.all { it in state.selKeys }
            FadeUp(3 + gi) {
            BiliCard(padding = 14.dp) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
                    Text(g.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary, modifier = Modifier.weight(1f))
                    GhostButton(if (allOn) "取消全选" else "全选", onClick = { state.toggleGroupAll(gi) })
                }
                g.items.forEachIndexed { ii, it ->
                    if (ii > 0) DividerLine(Modifier.padding(vertical = 2.dp))
                    ResultItemRow(state, it)
                }
            }
            }
        }
    }
}

@Composable
private fun ResultItemRow(state: AppState, it: ParseItem) {
    val p = LocalBiliPalette.current
    val on = it.key in state.selKeys
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .tap { state.toggleSel(it) }
            .padding(vertical = 9.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckCircle(on)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(it.title, fontSize = 13.5.sp, lineHeight = 19.sp, color = p.textPrimary,
                fontWeight = if (on) FontWeight.Medium else FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val parts = mutableListOf<String>()
            if (it.dur > 0) parts.add(dur(it.dur))
            val b = state.itemBytes(it)
            if (b > 0) parts.add("约 " + fmtSz(b))
            if (parts.isNotEmpty() || it.badge.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                    if (parts.isNotEmpty()) Text(parts.joinToString(" · "), fontSize = 11.sp, color = p.textTertiary)
                    if (it.badge.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        StatusTag(it.badge, p.warning, Color(0xFFFFF7E8))
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountCard(state: AppState) {
    val p = LocalBiliPalette.current
    BiliCard(modifier = Modifier.tap { state.goTab("setting") }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarImage(if (state.isLogin) state.faceLocal else "", if (state.isLogin) state.face else "", 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (state.isLogin) state.uname.ifEmpty { "B 站用户" } else "未登录", fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                Text(if (state.isLogin) "已登录 · 可下载高清晰度" else "点此登录，解锁 1080P / 4K",
                    fontSize = 12.sp, color = p.textSecondary, modifier = Modifier.padding(top = 3.dp))
            }
            Icon(BiliIcons.ChevronRight, contentDescription = null, tint = Color(0xFFC9CBD0), modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun MineCard(state: AppState) {
    val p = LocalBiliPalette.current
    BiliCard {
        CardTitle("我的内容", if (state.isLogin) "直接下载" else "登录后可用")
        if (state.isLogin) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MineTile("收藏夹", BiliIcons.Folder, Color(0xFFFB7299), Color(0xFFFFF0F4), Modifier.weight(1f)) { state.openMine("fav") }
                MineTile("稍后再看", BiliIcons.Clock, Color(0xFF00AEEC), Color(0xFFEEF8FF), Modifier.weight(1f)) { state.openMine("later") }
                MineTile("观看历史", BiliIcons.History, Color(0xFF8B6CF6), Color(0xFFF3F0FF), Modifier.weight(1f)) { state.openMine("hist") }
            }
            Text("收藏夹、稍后再看、观看记录，点开勾选就能下载。", fontSize = 11.5.sp, color = p.textTertiary,
                modifier = Modifier.padding(top = 10.dp))
        } else {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.surfaceSunken).padding(14.dp),
            ) {
                Text("登录后可查看并直接下载该账号的收藏夹、稍后再看与观看历史。", fontSize = 12.5.sp, lineHeight = 19.sp, color = p.textSecondary)
            }
            Spacer(Modifier.height(10.dp))
            PrimaryButton("去登录", onClick = { state.goTab("setting") }, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun MineTile(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, fg: Color, bg: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalBiliPalette.current
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .tap(onClick)
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(7.dp))
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = p.textPrimary)
    }
}

@Composable
private fun QuoteCard(state: AppState) {
    val p = LocalBiliPalette.current
    val q = state.quote
    BiliCard(modifier = Modifier.tap { state.nextQuote() }, padding = 15.dp) {
        AnimatedContent(
            targetState = q,
            transitionSpec = {
                (fadeIn(tween(260)) + slideInVertically(tween(300)) { it / 7 }) togetherWith fadeOut(tween(140))
            },
            label = "quote",
        ) { item ->
            Column {
                Row(verticalAlignment = Alignment.Top) {
                    Text(item.text, fontSize = 13.sp, lineHeight = 20.sp, color = p.textPrimary, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(6.dp)).background(p.accent.copy(alpha = 0.12f)).padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(item.tag, fontSize = 10.sp, color = p.accent, fontWeight = FontWeight.Medium)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("—— ${item.from}", fontSize = 11.5.sp, color = p.textTertiary, modifier = Modifier.weight(1f))
                    if (state.quoteBusy) {
                        CircularProgressIndicator(color = p.accent, strokeWidth = 1.8.dp, modifier = Modifier.size(14.dp))
                    } else {
                        Text("换一句", fontSize = 11.5.sp, color = p.accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
