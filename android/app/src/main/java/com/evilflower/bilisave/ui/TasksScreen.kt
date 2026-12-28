package com.evilflower.bilisave.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.evilflower.bilisave.AppState
import com.evilflower.bilisave.data.TaskUi
import com.evilflower.bilisave.data.size
import com.evilflower.bilisave.ui.theme.BiliIcons
import com.evilflower.bilisave.ui.theme.LocalBiliPalette
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class TaskGroup(val key: String, val tasks: List<TaskUi>)

private fun buildGroups(list: List<TaskUi>): List<TaskGroup> {
    val groups = mutableListOf<Pair<String, MutableList<TaskUi>>>()
    val map = HashMap<String, Int>()
    list.forEach { t ->
        val bv = t.bvid.trim()
        var key = if (bv.isNotEmpty()) "bv:$bv" else "t:${t.id}"
        var idx = if (bv.isNotEmpty()) map[key] else null
        if (idx != null && groups[idx].second.any { it.cid == t.cid }) {
            key = "t:${t.id}"
            idx = null
        }
        if (idx == null) {
            groups.add(key to mutableListOf(t))
            if (key.startsWith("bv:")) map[key] = groups.size - 1
        } else {
            groups[idx].second.add(t)
        }
    }
    return groups.map { TaskGroup(it.first, it.second) }
}

private val TASK_FILTERS = listOf("all" to "全部", "running" to "进行中", "done" to "已完成")

@Composable
fun TasksScreen(state: AppState, modifier: Modifier = Modifier) {
    val p = LocalBiliPalette.current
    val all = state.tasks
    Column(modifier.fillMaxSize().padding(top = 78.dp)) {
        Segmented(
            options = TASK_FILTERS,
            selected = state.taskFilter,
            onSelect = { state.taskFilter = it },
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        if (all.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 2.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                GhostButton("清空记录", onClick = { state.clearDoneTasks() }, color = p.textSecondary)
            }
        }
        AnimatedContent(
            targetState = state.taskFilter,
            modifier = Modifier.fillMaxWidth().weight(1f),
            transitionSpec = {
                val from = TASK_FILTERS.indexOfFirst { it.first == initialState }.coerceAtLeast(0)
                val to = TASK_FILTERS.indexOfFirst { it.first == targetState }.coerceAtLeast(0)
                val dir = if (to >= from) 1 else -1
                (slideInHorizontally(tween(280)) { dir * it / 3 } + fadeIn(tween(180, delayMillis = 30))) togetherWith
                    (slideOutHorizontally(tween(220)) { -dir * it / 3 } + fadeOut(tween(140)))
            },
            label = "taskFilter",
        ) { filter ->
            val filtered = when (filter) {
                "running" -> all.filter { it.active || it.status == "error" }
                "done" -> all.filter { it.status == "done" }
                else -> all
            }
            val groups = buildGroups(filtered)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 120.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (groups.isEmpty()) {
                    item {
                        BiliCard(padding = 28.dp) {
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(BiliIcons.Download, contentDescription = null, tint = p.textTertiary, modifier = Modifier.size(34.dp))
                                Spacer(Modifier.height(10.dp))
                                Text("还没有任务", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = p.textSecondary)
                                Text("去「解析」粘贴一个链接", fontSize = 12.sp, color = p.textTertiary, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
                items(groups, key = { it.key }) { g ->
                    FadeUp(0) {
                        if (g.tasks.size >= 2 && g.key.startsWith("bv:")) {
                            GroupTaskCard(state, g)
                        } else {
                            BiliCard(padding = 14.dp) { TaskCore(state, g.tasks[0], null) }
                        }
                    }
                }
            }
        }
    }
}

private fun taskErrText(e: String): String {
    val m = Regex("^HTTP (\\d{3})").find(e)
    if (m != null) {
        val c = m.groupValues[1]
        val tip = when (c) {
            "400" -> "请求错误"; "401" -> "无权限或需要登录"; "403" -> "被拒绝访问"
            "404" -> "文件不存在"; "410" -> "链接已失效"; "416" -> "下载区间错误"
            else -> if (c.startsWith("4")) "请求错误" else "服务器错误"
        }
        return "HTTP $c · $tip"
    }
    return e.ifEmpty { "失败" }
}

private fun detailText(t: TaskUi): String = when (t.status) {
    "download" -> "${size(t.done)} / ${size(t.total)} · ${size(t.speed)}/s"
    "merge" -> {
        val mp = if (t.mergePct > 0) " ${min(99, t.mergePct)}%" else ""
        if (t.stage == "burn") "正在合成弹幕…$mp" else "正在合并音视频…$mp"
    }
    "done" -> (if (t.quality.isNotEmpty()) t.quality + " · " else "") +
        size(if (t.total > 0) t.total else t.done) + (if (t.note.isNotEmpty()) " · " + t.note else "")
    "error" -> taskErrText(t.error)
    "cancel" -> "已取消"
    else -> "等待中…"
}

private fun groupTitle(t: TaskUi): String {
    val sub = t.sub.trim()
    if (sub.isNotEmpty()) return sub
    val n = Regex("\\s*P\\d+[\\s\\S]*$").replace(t.name, "").trim()
    return n.ifEmpty { t.name.ifEmpty { "视频" } }
}

private fun partLabel(t: TaskUi, title: String): String {
    val n = t.name
    if (title.isNotEmpty() && n.startsWith(title)) {
        val r = n.substring(title.length).replace(Regex("^[\\s\\-·]+"), "")
        if (r.isNotEmpty()) return r
    }
    return n.ifEmpty { "分P" }
}

@Composable
private fun GroupTaskCard(state: AppState, g: TaskGroup) {
    val p = LocalBiliPalette.current
    val ts = g.tasks
    val open = g.key in state.expandedGroups
    var active = 0; var err = 0; var cancel = 0; var doneCount = 0
    var total = 0L; var done = 0L; var allDone = true
    ts.forEach { t ->
        when (t.status) {
            "download", "merge", "wait", "parse" -> active++
            "error" -> err++
            "cancel" -> cancel++
            "done" -> doneCount++
        }
        if (t.status != "done") allDone = false
        total += max(0L, if (t.status == "done" && t.total <= 0) t.done else t.total)
        done += max(0L, if (t.status == "done") (if (t.total > 0) t.total else t.done) else t.done)
    }
    val (cls, text) = when {
        active > 0 -> "download" to "下载中"
        allDone -> "done" to "已完成"
        err > 0 -> "error" to (if (doneCount > 0) "部分失败" else "失败")
        cancel > 0 && cancel == ts.size -> "cancel" to "已取消"
        else -> "wait" to "进行中"
    }
    var meta = "${ts.size} 个分P"
    val pct: Int
    if (active > 0) {
        pct = if (total > 0) min(100.0, done * 100.0 / total).roundToInt() else 0
        meta += " · 总进度 $pct%"
    } else {
        pct = -1
        if (total > 0) meta += " · 共 " + size(total)
    }
    val rot by animateFloatAsState(if (open) 180f else 0f, label = "chev")
    val title = groupTitle(ts[0])
    BiliCard(padding = 14.dp) {
        Column(
            Modifier.fillMaxWidth().tap { state.toggleGroup(g.key) },
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, lineHeight = 20.sp,
                    color = p.textPrimary, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(8.dp))
                TaskStatusTag(cls, text)
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(meta, fontSize = 11.5.sp, color = p.textTertiary, modifier = Modifier.weight(1f))
                Text(if (open) "已展开" else "已折叠", fontSize = 10.5.sp, color = p.textTertiary,
                    modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(p.surfaceSunken).padding(horizontal = 5.dp, vertical = 1.dp))
                Spacer(Modifier.width(4.dp))
                Icon(BiliIcons.ChevronDown, contentDescription = null, tint = p.textTertiary,
                    modifier = Modifier.size(16.dp).rotate(rot))
            }
            if (pct >= 0) {
                Spacer(Modifier.height(8.dp))
                ProgressBar(pct / 100f)
            }
        }
        AnimatedVisibility(
            visible = open,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column {
                ts.forEach { t ->
                    DividerLine(Modifier.padding(vertical = 6.dp))
                    TaskCore(state, t, partLabel(t, title))
                }
            }
        }
    }
}

@Composable
private fun TaskStatusTag(cls: String, text: String) {
    val p = LocalBiliPalette.current
    val (fg, bg) = when (cls) {
        "download" -> p.info to Color(0xFFE8F6FF)
        "merge" -> p.accent to p.accent.copy(alpha = 0.12f)
        "done" -> p.success to Color(0xFFE9F9EF)
        "error" -> p.danger to Color(0xFFFFF0F2)
        else -> p.textSecondary to p.surfaceSunken
    }
    StatusTag(text, fg, bg)
}

@Composable
private fun TaskCore(state: AppState, t: TaskUi, headName: String?) {
    val p = LocalBiliPalette.current
    val isBurn = t.status == "merge" && t.stage == "burn"
    val stText = if (isBurn) "合成中" else t.statusText
    val stCls = when (t.status) {
        "download" -> "download"
        "merge" -> "merge"
        "done" -> "done"
        "error" -> "error"
        else -> t.status
    }
    val pct = when {
        t.status == "done" -> 100f
        t.status == "merge" && t.mergePct >= 0 -> min(100, t.mergePct).toFloat()
        else -> t.progress.coerceIn(0.0, 100.0).toFloat()
    } / 100f
    val barColor = when (t.status) {
        "done" -> p.success
        "error", "cancel" -> p.danger
        else -> null
    }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Top) {
            Text(headName ?: t.name, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium,
                color = p.textPrimary, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(8.dp))
            TaskStatusTag(stCls, stText)
        }
        Spacer(Modifier.height(8.dp))
        ProgressBar(pct, color = barColor)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(detailText(t), fontSize = 11.5.sp, color = if (t.status == "error") p.danger else p.textSecondary,
                modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            val fn = t.path.substringAfterLast('/')
            if (fn.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Text(fn, fontSize = 10.5.sp, color = p.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 130.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (t.status) {
                "download", "merge", "wait", "parse" -> {
                    SoftButton("取消", onClick = { state.cancelTask(t.id) }, danger = true)
                }
                "error", "cancel" -> {
                    SoftButton("删除", onClick = { state.removeTask(t.id) }, danger = true)
                    SoftButton("重试", onClick = { state.retryTask(t.id) })
                }
                "done" -> {
                    SoftButton("移出列表", onClick = { state.removeTask(t.id) })
                    SoftButton("分享", onClick = { state.shareFile(t.uri, t.name) })
                    SoftButton("删除", onClick = { state.askDeleteTask(t) }, danger = true)
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(p.accent)
                            .tap { state.openFile(t.uri, t.name) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (t.kind == "url") "打开" else "播放", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
