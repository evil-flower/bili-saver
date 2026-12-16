package com.evilflower.bilisave.cmp

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.evilflower.bilisave.cmp.ui.Bg
import com.evilflower.bilisave.cmp.ui.BiliSaverTheme
import com.evilflower.bilisave.cmp.ui.Ink
import com.evilflower.bilisave.cmp.ui.LiquidTabBar
import com.evilflower.bilisave.cmp.ui.LiquidTabItem
import com.evilflower.bilisave.cmp.ui.Line
import com.evilflower.bilisave.cmp.ui.Pink
import com.evilflower.bilisave.cmp.ui.Sub
import com.evilflower.bilisave.cmp.ui.GlassSurface
import com.skydoves.cloudy.Sky
import com.skydoves.cloudy.rememberSky
import com.skydoves.cloudy.sky
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { BiliSaverTheme { App() } }
    }
}

@Composable
private fun GlassTopBar(sky: Sky, version: String) {
    val shape = RoundedCornerShape(24.dp)
    GlassSurface(
        sky = sky,
        modifier = Modifier
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .fillMaxWidth()
            .height(54.dp)
            .shadow(
                elevation = 12.dp,
                shape = shape,
                clip = false,
                ambientColor = Color(0x1418191C),
                spotColor = Color(0x1E18191C)
            ),
        shape = shape,
        blurRadius = 170,
        tint = Color.White.copy(alpha = 0.26f)
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("bili-saver ", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text("下载器", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Pink)
            Spacer(Modifier.weight(1f))
            Text("v$version", fontSize = 11.sp, color = Sub,
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White.copy(alpha = 0.75f))
                    .padding(horizontal = 8.dp, vertical = 3.dp))
        }
    }
}

private val TABS = listOf(
    LiquidTabItem("解析", Icons.Filled.Home),
    LiquidTabItem("下载", Icons.Filled.List),
    LiquidTabItem("日志", Icons.Filled.Info),
    LiquidTabItem("设置", Icons.Filled.Settings)
)

@Composable
fun App() {
    val sky = rememberSky()
    val context = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var activeDownloads by remember { mutableIntStateOf(0) }
    val navItems = remember(activeDownloads) {
        TABS.mapIndexed { index, item ->
            if (index == 1) item.copy(badge = activeDownloads) else item
        }
    }

    LaunchedEffect(tab) { sky.invalidate(durationMillis = 360) }
    LaunchedEffect(Unit) {
        while (true) {
            activeDownloads = withContext(Dispatchers.IO) {
                val arr = runCatching {
                    JSONArray(DownloadManager.get(context).tasksJson())
                }.getOrNull()
                var count = 0
                for (i in 0 until (arr?.length() ?: 0)) {
                    val status = arr!!.getJSONObject(i).optString("status")
                    if (status != "done" && status != "deleted") count++
                }
                count
            }
            kotlinx.coroutines.delay(1000)
        }
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
        Box(
            Modifier
                .align(Alignment.TopStart)
                .offset(x = (-60).dp, y = (-40).dp)
                .size(300.dp)
                .background(
                    Brush.radialGradient(
                        0.0f to Pink.copy(alpha = 0.30f),
                        0.55f to Pink.copy(alpha = 0.10f),
                        1.0f to Color.Transparent
                    )
                )
        )
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 70.dp, y = 60.dp)
                .size(320.dp)
                .background(
                    Brush.radialGradient(
                        0.0f to Color(0xFF7C8CFF).copy(alpha = 0.24f),
                        0.6f to Color(0xFF7C8CFF).copy(alpha = 0.08f),
                        1.0f to Color.Transparent
                    )
                )
        )
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .offset(x = (-40).dp, y = 40.dp)
                .size(260.dp)
                .background(
                    Brush.radialGradient(
                        0.0f to Pink.copy(alpha = 0.28f),
                        0.6f to Pink.copy(alpha = 0.08f),
                        1.0f to Color.Transparent
                    )
                )
        )

        // 背景内容：被玻璃采样的那一层
        Box(Modifier.fillMaxSize().sky(sky).systemBarsPadding()) {
            // 页面切换：纯左右平移。往右侧 Tab 切 → 新页从右推进、旧页左移退出；反之相反。
            // 不加缩放、不做上下浮动。
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (
                        slideInHorizontally(
                            animationSpec = tween(280, easing = FastOutSlowInEasing)
                        ) { width -> dir * width } + fadeIn(tween(180))
                    ).togetherWith(
                        slideOutHorizontally(
                            animationSpec = tween(280, easing = FastOutSlowInEasing)
                        ) { width -> -dir * width } + fadeOut(tween(180))
                    )
                },
                modifier = Modifier.fillMaxSize(),
                label = "page"
            ) { t ->
                when (t) {
                    0 -> ParseScreen()
                    1 -> TasksScreen()
                    2 -> ChangelogScreen()
                    else -> SettingsScreen()
                }
            }
        }

        GlassTopBar(sky = sky, version = BuildConfig.VERSION_NAME)

        LiquidTabBar(
            sky = sky,
            selected = tab,
            items = navItems,
            onSelect = { tab = it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp)
        )
    }
}

@Composable
fun ParseScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<JSONObject?>(null) }
    var qualities by remember { mutableStateOf<List<Pair<Int, String>>>(emptyList()) }
    var qn by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<MutableSet<String>>(mutableSetOf()) }

    fun parse() {
        if (url.isBlank()) return
        loading = true; error = ""; result = null; qualities = emptyList(); selected = mutableSetOf()
        scope.launch {
            val r = withContext(Dispatchers.IO) { BiliApi.parse(url) }
            loading = false
            if (r.optBoolean("ok")) {
                result = r
                r.optJSONArray("groups")?.let { gs ->
                    if (r.optInt("count") == 1 && gs.length() > 0) {
                        val it0 = gs.getJSONObject(0).getJSONArray("items").getJSONObject(0)
                        selected.add(keyOf(it0))
                    }
                }
                // 真实可选清晰度
                val q = withContext(Dispatchers.IO) {
                    val groups = r.optJSONArray("groups")
                    val it0 = groups?.getJSONObject(0)?.getJSONArray("items")?.getJSONObject(0)
                    BiliApi.qualities(
                        r.optString("kind"),
                        it0?.optString("bvid") ?: "",
                        it0?.optLong("cid") ?: 0L,
                        it0?.optLong("ep") ?: 0L
                    )
                }
                if (q.optBoolean("ok")) {
                    val arr = q.optJSONArray("items")
                    val list = mutableListOf<Pair<Int, String>>()
                    for (i in 0 until (arr?.length() ?: 0)) {
                        val o = arr!!.getJSONObject(i)
                        list.add(o.optInt("qn") to o.optString("name"))
                    }
                    qualities = list
                }
            } else {
                error = r.optString("msg", "解析失败")
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp, 78.dp, 12.dp, 126.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(Color.White),
            shape = RoundedCornerShape(18.dp)
        ) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = url,
                            onValueChange = { url = it },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("粘贴 B 站链接或分享文案", fontSize = 13.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { parse() })
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { parse() },
                            enabled = !loading,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Pink)
                        ) { Text(if (loading) "解析中" else "解析", fontSize = 13.sp) }
                    }
                    if (error.isNotEmpty()) {
                        Text(error, color = Color(0xFFF5445B), fontSize = 12.sp,
                            modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
        }

        result?.let { r ->
            item {
                Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(Color.White),
            shape = RoundedCornerShape(18.dp)
        ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(r.optString("title"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                            color = Ink, maxLines = 2)
                        Text("${r.optString("owner")} · 共 ${r.optInt("count")} 项",
                            fontSize = 12.sp, color = Sub, modifier = Modifier.padding(top = 4.dp))

                        if (qualities.isNotEmpty()) {
                            Text("清晰度", fontSize = 12.sp, color = Sub,
                                modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                            FlowRowSimple(qualities, qn) { qn = it }
                        }
                    }
                }
            }

            val groups = r.optJSONArray("groups")
            if (groups != null) {
                for (gi in 0 until groups.length()) {
                    val g = groups.getJSONObject(gi)
                    item {
                        Text(g.optString("name"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF61666D), modifier = Modifier.padding(4.dp))
                    }
                    val arr = g.optJSONArray("items")
                    val idx = buildList { for (i in 0 until (arr?.length() ?: 0)) add(i) }
                    items(idx) { i ->
                        val it0 = arr!!.getJSONObject(i)
                        val k = keyOf(it0)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    if (selected.contains(k)) selected.remove(k) else selected.add(k)
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = selected.contains(k),
                                onCheckedChange = {
                                    if (selected.contains(k)) selected.remove(k) else selected.add(k)
                                },
                                colors = CheckboxDefaults.colors(checkedColor = Pink)
                            )
                            Column(Modifier.weight(1f)) {
                                Text(it0.optString("title"), fontSize = 14.sp, maxLines = 1, color = Ink)
                                val dur = it0.optLong("dur")
                                if (dur > 0) Text(fmtDur(dur), fontSize = 11.sp, color = Sub)
                            }
                        }
                    }
                }
            }

            item {
                Button(
                    onClick = {
                        scope.launch {
                            val arr = JSONArray()
                            val gs = r.optJSONArray("groups")!!
                            for (gi in 0 until gs.length()) {
                                val list = gs.getJSONObject(gi).optJSONArray("items") ?: continue
                                for (i in 0 until list.length()) {
                                    val o = list.getJSONObject(i)
                                    if (!selected.contains(keyOf(o))) continue
                                    arr.put(JSONObject().apply {
                                        put("kind", r.optString("kind"))
                                        put("bvid", o.optString("bvid"))
                                        put("cid", o.optLong("cid"))
                                        put("ep", o.optLong("ep"))
                                        put("aid", o.optLong("aid"))
                                        put("qn", qn)
                                        put("audioOnly", false)
                                        put("title", o.optString("title"))
                                    })
                                }
                            }
                            if (arr.length() > 0) {
                                withContext(Dispatchers.IO) {
                                    DownloadManager.get(ctx).add(arr, null)
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Pink)
                ) { Text("开始下载（${selected.size}）", fontSize = 15.sp) }
            }
        }
    }
}

@Composable
private fun FlowRowSimple(items: List<Pair<Int, String>>, current: Int, onPick: (Int) -> Unit) {
    Column {
        items.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (q, name) ->
                    val on = q == current
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (on) Pink.copy(alpha = 0.12f) else Color(0xFFF7F7F9))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onPick(q) }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text(name, fontSize = 12.sp, color = if (on) Pink else Color(0xFF61666D))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
fun TasksScreen() {
    val ctx = LocalContext.current
    var tasks by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    LaunchedEffect(Unit) {
        while (true) {
            val arr = withContext(Dispatchers.IO) {
                runCatching { JSONArray(DownloadManager.get(ctx).tasksJson()) }.getOrNull()
            }
            tasks = buildList {
                for (i in 0 until (arr?.length() ?: 0)) add(arr!!.getJSONObject(i))
            }
            kotlinx.coroutines.delay(900)
        }
    }
    if (tasks.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("还没有任务", color = Sub, fontSize = 13.sp)
        }
        return
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp, 78.dp, 12.dp, 126.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(tasks) { t ->
            Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(Color.White),
            shape = RoundedCornerShape(18.dp)
        ) {
                Column(Modifier.padding(14.dp)) {
                    Row {
                        Text(t.optString("name"), fontSize = 14.sp, maxLines = 2,
                            modifier = Modifier.weight(1f), color = Ink)
                        Text(t.optString("statusText"), fontSize = 11.sp, color = Pink)
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { (t.optDouble("progress") / 100.0).toFloat() },
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                        color = Pink,
                        trackColor = Color(0xFFF1F2F4)
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${sizeText(t.optLong("done"))} / ${sizeText(t.optLong("total"))}" +
                            if (t.optLong("speed") > 0) " · ${sizeText(t.optLong("speed"))}/s" else "",
                        fontSize = 11.sp, color = Sub
                    )
                }
            }
        }
    }
}

private data class ReleaseNote(val version: String, val lines: List<String>)

@Composable
fun ChangelogScreen() {
    val notes = remember {
        listOf(
            ReleaseNote("1.0.0", listOf(
                "首个版本：解析、清晰度、下载、合并、登录与设置",
                "iOS 26 风格悬浮液态玻璃底栏（Compose 预览实现）",
                "长按拖动滑块、弹簧吸附与流体形变",
                "Android 12 以下与低内存设备自动降级"
            ))
        )
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp, 78.dp, 12.dp, 126.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(142.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFFFFB3CA), Color(0xFFC7CFFF), Color(0xFFA9E5F4))
                        )
                    )
                    .padding(20.dp)
            ) {
                Column(Modifier.align(Alignment.BottomStart)) {
                    Text(
                        "Liquid Glass",
                        color = Color.White,
                        fontSize = 25.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "上下滑动此页，观察彩色内容从底栏后方穿过",
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
        }
        items(notes) { note ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(Color.White.copy(alpha = 0.94f)),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        note.version,
                        color = Pink,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    note.lines.forEach { line ->
                        Text(
                            "· $line",
                            color = Ink,
                            fontSize = 12.sp,
                            lineHeight = 19.sp,
                            modifier = Modifier.padding(top = 5.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    val dm = remember { DownloadManager.get(ctx) }
    var cfg by remember { mutableStateOf(JSONObject(dm.configJson())) }
    var version by remember { mutableStateOf(cfg.optString("version")) }

    LaunchedEffect(Unit) { cfg = JSONObject(dm.configJson()) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(12.dp, 78.dp, 12.dp, 126.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(Color.White),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("关于", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                Text("bili-saver v$version（Compose 界面预览）", fontSize = 12.sp, color = Sub,
                    modifier = Modifier.padding(top = 6.dp))
                Text("第三方开源客户端 · 非官方，与哔哩哔哩无关联。",
                    fontSize = 12.sp, color = Sub, modifier = Modifier.padding(top = 4.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(Color.White),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("账号", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                Text(
                    if (cfg.optBoolean("isLogin")) "已登录：${cfg.optString("uname")}" else "未登录",
                    fontSize = 12.sp, color = Sub, modifier = Modifier.padding(top = 6.dp)
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { ctx.startActivity(Intent(ctx, LoginActivity::class.java)) },
                    colors = ButtonDefaults.buttonColors(containerColor = Pink),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("一键登录", fontSize = 13.sp) }
            }
        }
    }
}

private fun keyOf(o: JSONObject) =
    (o.optString("bvid")) + "|" + o.optLong("cid") + "|" + o.optLong("ep")

private fun fmtDur(sec: Long): String {
    val m = sec / 60
    val s = sec % 60
    return if (m >= 60) "${m / 60}小时${m % 60}分" else "${m}分${if (s < 10) "0$s" else "$s"}秒"
}

private fun sizeText(b: Long): String {
    if (b <= 0) return "0 B"
    var v = b.toDouble(); var i = 0
    val u = arrayOf("B", "KB", "MB", "GB")
    while (v >= 1024 && i < 3) { v /= 1024; i++ }
    return String.format("%.1f %s", v, u[i])
}
