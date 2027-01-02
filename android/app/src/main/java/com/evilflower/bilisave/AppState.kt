package com.evilflower.bilisave

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.evilflower.bilisave.data.Cfg
import com.evilflower.bilisave.data.MineFolder
import com.evilflower.bilisave.data.MineItem
import com.evilflower.bilisave.data.ParseItem
import com.evilflower.bilisave.data.ParseResult
import com.evilflower.bilisave.data.QnItem
import com.evilflower.bilisave.data.Quote
import com.evilflower.bilisave.data.SavedDir
import com.evilflower.bilisave.data.SizeRec
import com.evilflower.bilisave.data.TaskUi
import com.evilflower.bilisave.data.UpdateInfo
import com.evilflower.bilisave.data.codecName
import com.evilflower.bilisave.data.fmtSz
import com.evilflower.bilisave.data.fmtVer
import com.evilflower.bilisave.data.modeName
import com.evilflower.bilisave.data.parseFolders
import com.evilflower.bilisave.data.parseMineItems
import com.evilflower.bilisave.data.parseQnItems
import com.evilflower.bilisave.data.parseResult
import com.evilflower.bilisave.data.parseSizeRec
import com.evilflower.bilisave.data.parseTasks
import com.evilflower.bilisave.data.size
import com.evilflower.bilisave.data.verLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

sealed interface SubPage {
    data object None : SubPage
    data object About : SubPage
    data class Mine(val kind: String) : SubPage
    data object CustomDl : SubPage
}

data class PickerOption(val value: String, val title: String, val subtitle: String = "")
data class PickerData(
    val title: String,
    val options: List<PickerOption>,
    val selected: String = "",
    val hint: String = "",
    val onPick: (String) -> Unit,
)
data class ConfirmData(
    val title: String,
    val desc: String,
    val okText: String = "确定",
    val danger: Boolean = false,
    val onOk: () -> Unit,
)

/**
 * 全局 UI 状态与业务动作（Compose 版）。后端沿用 Java 的 BiliApi / DownloadManager / UpdateChecker 等。
 */
class AppState(val activity: MainActivity) {
    val dm: DownloadManager = DownloadManager.get(activity)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = activity.getSharedPreferences("bilisave", android.content.Context.MODE_PRIVATE)

    // ---------------- 配置 / 账号 ----------------
    var cfg by mutableStateOf(Cfg())
        private set
    var isLogin by mutableStateOf(false)
        private set
    var uname by mutableStateOf("")
        private set
    var face by mutableStateOf("")
        private set
    var faceLocal by mutableStateOf("")
        private set
    var version by mutableStateOf("")
        private set
    var versionCode by mutableStateOf(0)
        private set

    init {
        reloadConfig()
    }

    fun reloadConfig() {
        val o = try {
            JSONObject(dm.configJson())
        } catch (e: Exception) {
            JSONObject()
        }
        val recentList = mutableListOf<SavedDir>()
        val rArr = o.optJSONArray("recentDirs")
        if (rArr != null) {
            for (i in 0 until rArr.length()) {
                val item = rArr.optJSONObject(i) ?: continue
                val u = item.optString("uri", "").trim()
                val l = item.optString("label", "").trim()
                if (u.isNotEmpty() && l.isNotEmpty()) recentList.add(SavedDir(u, l))
            }
        }
        cfg = Cfg(
            threads = o.optInt("threads", 8),
            maxTask = o.optInt("maxTask", 2),
            qn = o.optInt("qn", 80),
            danmaku = o.optBoolean("danmaku", false),
            autoSave = o.optBoolean("autoSave", true),
            customTreeUri = o.optString("customTreeUri", ""),
            customDirLabel = o.optString("customDirLabel", ""),
            recentDirs = recentList,
            codec = o.optString("codec", "auto").ifEmpty { "auto" },
            mode = o.optString("mode", "both").ifEmpty { "both" },
            danmakuMode = if (o.optString("danmakuMode", "burn") == "xml") "xml" else "burn",
            dmOpacity = normOpacity(o.optInt("dmOpacity", 100)),
            dmArea = normArea(o.optInt("dmArea", 50)),
            updNoAuto = o.optBoolean("updNoAuto", false),
            updNoMinor = o.optBoolean("updNoMinor", false),
        )
        isLogin = o.optBoolean("isLogin", false)
        uname = o.optString("uname", "")
        face = o.optString("face", "")
        faceLocal = o.optString("faceLocal", "")
        version = o.optString("version", "?")
        versionCode = o.optInt("versionCode", 0)
    }

    fun persistCfg() {
        val c = cfg
        dm.saveConfig(c.threads, c.maxTask, c.qn, c.danmaku, c.autoSave, c.codec, c.mode, c.danmakuMode, c.dmOpacity, c.dmArea)
    }

    fun updateCfg(transform: (Cfg) -> Cfg) {
        cfg = transform(cfg)
        persistCfg()
    }

    fun setUpdatePrefs(noAuto: Boolean, noMinor: Boolean) {
        UpdateChecker.setAutoPrefs(activity, noAuto, noMinor)
        cfg = cfg.copy(updNoAuto = noAuto, updNoMinor = noMinor)
    }

    val currentDirDisplay: String
        get() = when {
            cfg.customTreeUri.isNotEmpty() -> cfg.customDirLabel.ifEmpty { "自定义目录" }
            cfg.autoSave -> "Download/bili-saver"
            else -> "应用私有目录"
        }

    val shortDirButtonLabel: String
        get() {
            val raw = when {
                cfg.customTreeUri.isNotEmpty() -> cfg.customDirLabel.substringAfterLast('/').ifEmpty { cfg.customDirLabel }.ifEmpty { "自定义" }
                cfg.autoSave -> "Download/bili-saver"
                else -> "私有目录"
            }
            return if (raw.length > 14) raw.take(13) + "…" else raw
        }

    private fun serializeRecentDirs(list: List<SavedDir>): String {
        val arr = JSONArray()
        list.forEach { d ->
            arr.put(JSONObject().put("uri", d.uri).put("label", d.label))
        }
        return arr.toString()
    }

    fun onCustomDirPicked(treeUri: Uri) {
        val uriStr = treeUri.toString()
        val label = DownloadManager.treeLabel(activity, treeUri).ifEmpty { "自定义目录" }
        val updatedRecent = (listOf(SavedDir(uriStr, label)) + cfg.recentDirs.filterNot { it.uri == uriStr }).take(8)
        dm.saveCustomDir(uriStr, label, serializeRecentDirs(updatedRecent))
        cfg = cfg.copy(
            autoSave = true,
            customTreeUri = uriStr,
            customDirLabel = label,
            recentDirs = updatedRecent,
        )
        persistCfg()
        toast("保存目录已设为：$label")
    }

    fun openDirSelector() {
        val opts = mutableListOf<PickerOption>()
        opts.add(PickerOption("__pick_new__", "＋ 选择文件夹…", "打开系统文件夹选择器（例如选择 b站缓存/冥想）"))
        cfg.recentDirs.forEach { d ->
            opts.add(PickerOption(d.uri, d.label, "自定义目录 · 点此一键切换"))
        }
        opts.add(PickerOption("__default__", "默认目录（Download/bili-saver）", "系统下载目录，相册与文件管理器直接可见"))
        opts.add(PickerOption("__private__", "应用私有目录", "Android/data/com.evilflower.bilisave/files/bili-saver"))
        val curSel = when {
            cfg.customTreeUri.isNotEmpty() -> cfg.customTreeUri
            cfg.autoSave -> "__default__"
            else -> "__private__"
        }
        picker = PickerData(
            title = "下载保存位置",
            options = opts,
            selected = curSel,
            hint = "选过的自定义文件夹会自动记住，在解析页和设置页都可随时一键切换。",
            onPick = { v ->
                when (v) {
                    "__pick_new__" -> {
                        val initUri = cfg.customTreeUri.takeIf { it.isNotEmpty() }
                            ?.let { runCatching { Uri.parse(it) }.getOrNull() }
                        activity.launchDirPicker(initUri)
                    }
                    "__default__" -> {
                        dm.saveCustomDir("", "", serializeRecentDirs(cfg.recentDirs))
                        cfg = cfg.copy(autoSave = true, customTreeUri = "", customDirLabel = "")
                        persistCfg()
                        toast("已恢复默认：Download/bili-saver")
                    }
                    "__private__" -> {
                        dm.saveCustomDir("", "", serializeRecentDirs(cfg.recentDirs))
                        cfg = cfg.copy(autoSave = false, customTreeUri = "", customDirLabel = "")
                        persistCfg()
                        toast("已切换至应用私有目录")
                    }
                    else -> {
                        val hit = cfg.recentDirs.firstOrNull { it.uri == v }
                        if (hit != null) {
                            val reordered = listOf(hit) + cfg.recentDirs.filterNot { it.uri == v }
                            dm.saveCustomDir(hit.uri, hit.label, serializeRecentDirs(reordered))
                            cfg = cfg.copy(
                                autoSave = true,
                                customTreeUri = hit.uri,
                                customDirLabel = hit.label,
                                recentDirs = reordered,
                            )
                            persistCfg()
                            toast("保存目录已切换为：${hit.label}")
                        }
                    }
                }
            },
        )
    }

    // ---------------- 页面导航 ----------------
    var tab by mutableStateOf("parse")
        private set
    var page by mutableStateOf<SubPage>(SubPage.None)
        private set
    var parseScrollTopTick by mutableStateOf(0)

    fun goTab(t: String) {
        if (t != "parse" && t != "tasks" && t != "setting") return
        if (tab == t) return
        tab = t
        if (t == "tasks") pollTasks()
    }

    fun openAbout() { page = SubPage.About }
    fun openCustom() { page = SubPage.CustomDl }

    fun closePage() {
        when (val p = page) {
            is SubPage.Mine -> {
                if (p.kind == "fav" && mineView == "items") {
                    mineView = "folders"
                    mineSel = emptySet()
                    mineGen++
                } else {
                    page = SubPage.None
                    mineGen++
                }
            }
            else -> page = SubPage.None
        }
    }

    fun handleBack() {
        if (qrVisible) { closeQrLogin(); return }
        if (clipAsk != null) { clipAsk = null; return }
        if (updDialog != null) { dismissUpdateDialog(); return }
        if (picker != null) { picker = null; return }
        if (confirm != null) { confirm = null; return }
        if (page != SubPage.None) { closePage(); return }
        if (tab != "parse") { goTab("parse"); return }
        activity.moveTaskToBack(true)
    }

    // ---------------- Toast ----------------
    var toastMsg by mutableStateOf("")
        private set
    var toastSeq by mutableStateOf(0)
        private set
    private var toastJob: Job? = null

    fun toast(msg: String) {
        toastMsg = msg
        toastSeq++
        toastJob?.cancel()
        toastJob = scope.launch {
            delay(1900)
            if (toastMsg == msg) toastMsg = ""
        }
    }

    var picker by mutableStateOf<PickerData?>(null)
    var confirm by mutableStateOf<ConfirmData?>(null)
    var clipAsk by mutableStateOf<String?>(null)
        private set

    // ---------------- 启动 ----------------
    private var started = false

    fun start() {
        if (started) return
        started = true
        pollTasks()
        scope.launch {
            while (isActive) {
                delay(1000)
                pollTasks()
            }
        }
        scope.launch {
            delay(1600)
            checkUpdate(auto = true)
        }
        loadQuoteInitial()
        if (isLogin && uname.isEmpty()) refreshUser(silent = true) else if (isLogin) cacheAvatar()
        val shared = activity.consumePendingShared()
        if (shared.isNotEmpty()) handleShared(shared)
    }

    // ---------------- 任务 ----------------
    var tasks by mutableStateOf<List<TaskUi>>(emptyList())
        private set
    var taskFilter by mutableStateOf("all")
    var expandedGroups by mutableStateOf<Set<String>>(emptySet())

    val runningCount: Int get() = tasks.count { it.active }

    fun pollTasks() {
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                try { parseTasks(dm.tasksJson()) } catch (e: Exception) { emptyList() }
            }
            if (tasks != list) tasks = list
            if (runningCount == 0) activity.releaseWakeLock()
        }
    }

    fun cancelTask(id: String) {
        dm.cancel(id)
        toast("已取消")
        scope.launch { delay(200); pollTasks() }
    }

    fun retryTask(id: String) {
        dm.retry(id)
        toast("重新开始")
        scope.launch { delay(200); pollTasks() }
    }

    fun removeTask(id: String) {
        dm.remove(id)
        tasks = tasks.filterNot { it.id == id }
    }

    fun clearDoneTasks() {
        dm.clearDone()
        tasks = tasks.filter { it.active }
    }

    fun askDeleteTask(t: TaskUi) {
        val isFile = t.kind == "url"
        confirm = ConfirmData(
            title = if (isFile) "删除已下载的文件？" else "删除已下载的视频？",
            desc = "将同时删除原文件并移出任务列表，删除后无法恢复。",
            okText = "删除",
            danger = true,
            onOk = {
                scope.launch {
                    val r = withContext(Dispatchers.IO) {
                        try { dm.deleteTask(t.id) } catch (e: Exception) { JSONObject() }
                    }
                    if (!r.optBoolean("ok", false)) {
                        toast(r.optString("msg", "删除失败").ifEmpty { "删除失败" })
                    } else {
                        tasks = tasks.filterNot { it.id == t.id }
                        toast("已删除文件并移出列表")
                        pollTasks()
                    }
                }
            },
        )
    }

    fun toggleGroup(key: String) {
        expandedGroups = if (key in expandedGroups) expandedGroups - key else expandedGroups + key
    }

    // ---------------- 解析 ----------------
    var urlInput by mutableStateOf("")
    var parsing by mutableStateOf(false)
        private set
    var parseError by mutableStateOf("")
        private set
    var parsed by mutableStateOf<ParseResult?>(null)
        private set
    var selKeys by mutableStateOf<Set<String>>(emptySet())
        private set
    var qnList by mutableStateOf<List<QnItem>?>(null)
        private set
    var sizes by mutableStateOf<Map<Int, SizeRec>>(emptyMap())
        private set
    var qualDrm by mutableStateOf(false)
        private set
    var parseMode by mutableStateOf("both")
    private var parseSeq = 0
    private val sizeCache = HashMap<String, SizeRec>()

    val drm: Boolean get() = qualDrm || sizes.values.any { it.drm }
    val effCodecValue: String get() = effCodec(cfg.codec)
    val dmControlsOn: Boolean get() = cfg.danmaku && cfg.danmakuMode != "xml"

    fun doParse(raw: String) {
        val url = raw.trim().ifEmpty { urlInput.trim() }
        if (url.isEmpty()) { toast("先粘个链接"); return }
        urlInput = url
        parsing = true
        parseError = ""
        parsed = null
        selKeys = emptySet()
        qnList = null
        sizes = emptyMap()
        qualDrm = false
        val seq = ++parseSeq
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                try { BiliApi.parse(url) } catch (e: Exception) {
                    JSONObject().put("ok", false).put("msg", e.message ?: "解析失败")
                }
            }
            if (seq != parseSeq) return@launch
            parsing = false
            if (!r.optBoolean("ok", false)) {
                parseError = r.optString("msg", "解析失败").ifEmpty { "解析失败" }
                return@launch
            }
            val res = parseResult(r)
            parsed = res
            parseMode = if (cfg.mode == "video" || cfg.mode == "audio") cfg.mode else "both"
            val auto = res.groups.flatMap { it.items }.filter { it.cur }
            selKeys = when {
                auto.isNotEmpty() -> auto.map { it.key }.toSet()
                res.count == 1 && res.groups.size == 1 && res.groups[0].items.size == 1 ->
                    setOf(res.groups[0].items[0].key)
                else -> emptySet()
            }
            probeQualities(seq)
        }
    }

    private fun probeQualities(seq: Int = parseSeq) {
        val p = parsed ?: return
        val first = p.groups.firstOrNull()?.items?.firstOrNull() ?: return
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                try { BiliApi.qualities(p.kind, first.bvid, first.aid, first.cid, first.ep) } catch (e: Exception) { JSONObject() }
            }
            if (seq != parseSeq) return@launch
            if (res.optBoolean("drm", false)) qualDrm = true
            if (res.optBoolean("ok", false)) {
                val items = parseQnItems(res)
                if (items.isNotEmpty()) {
                    qnList = items
                    if (items.none { it.qn == cfg.qn }) {
                        cfg = cfg.copy(qn = 0)
                        persistCfg()
                    }
                }
            }
            probeSizes(p, seq)
        }
    }

    private fun probeSizes(p: ParseResult, seq: Int) {
        val first = p.groups.firstOrNull()?.items?.firstOrNull() ?: return
        val qnAll = qnList?.takeIf { it.isNotEmpty() }?.map { it.qn } ?: QN_ORDER
        val codec = cfg.codec.ifEmpty { "auto" }
        val map = sizes.toMutableMap()
        val pending = mutableListOf<Int>()
        (listOf(0) + qnAll).forEach { qn ->
            val ck = "$codec|${first.key}|$qn"
            val cached = sizeCache[ck]
            if (cached != null) map[qn] = cached else {
                map[qn] = SizeRec(loading = true)
                pending.add(qn)
            }
        }
        sizes = map
        if (pending.isEmpty()) return
        val queue = pending.toMutableList()
        scope.launch {
            val workers = List(3) {
                launch {
                    while (true) {
                        val qn = synchronized(queue) { if (queue.isEmpty()) null else queue.removeAt(0) } ?: break
                        val res = withContext(Dispatchers.IO) {
                            try { BiliApi.qualitySize(p.kind, first.bvid, first.aid, first.cid, first.ep, qn, codec) } catch (e: Exception) { null }
                        }
                        if (seq != parseSeq) break
                        val rec = parseSizeRec(res, qn, isLogin)
                        sizeCache["$codec|${first.key}|$qn"] = rec
                        if (seq == parseSeq) sizes = sizes + (qn to rec)
                    }
                }
            }
            workers.joinAll()
        }
    }

    fun resetSizeProbe() {
        sizeCache.clear()
        sizes = emptyMap()
        qualDrm = false
        if (parsed != null) probeQualities()
    }

    fun setQn(q: Int) {
        if (cfg.qn == q) return
        cfg = cfg.copy(qn = q)
        persistCfg()
    }

    fun selectParseMode(m: String) {
        parseMode = if (m == "video" || m == "audio") m else "both"
    }

    fun setCodec(c: String) {
        val nc = if (c == "avc" || c == "hevc" || c == "av1") c else "auto"
        val same = effCodec(cfg.codec) == effCodec(nc)
        cfg = cfg.copy(codec = nc)
        persistCfg()
        if (!same && parsed != null) resetSizeProbe()
    }

    fun selectQnList(): List<QnItem> =
        listOf(QnItem(0, "自动")) + (qnList ?: QN_ORDER.map { QnItem(it, qnNameSafe(it)) })

    private fun qnNameSafe(q: Int): String = com.evilflower.bilisave.data.qnName(q)

    fun toggleSel(it: ParseItem) {
        selKeys = if (it.key in selKeys) selKeys - it.key else selKeys + it.key
    }

    fun toggleGroupAll(groupIndex: Int) {
        val items = parsed?.groups?.getOrNull(groupIndex)?.items ?: return
        val keys = items.map { it.key }
        val allOn = keys.isNotEmpty() && keys.all { it in selKeys }
        selKeys = if (allOn) selKeys - keys.toSet() else selKeys + keys.toSet()
    }

    fun effRec(): SizeRec? {
        val rec = sizes[cfg.qn]
        if (rec != null && rec.ok) return rec
        if (cfg.qn != 0) {
            val a = sizes[0]
            if (a != null && a.ok) return a
        }
        return null
    }

    fun recModeBytes(rec: SizeRec): Long = when (parseMode) {
        "audio" -> rec.abytes
        "video" -> if (rec.vbytes > 0) rec.vbytes else max(0, rec.bytes - rec.abytes)
        else -> rec.bytes
    }

    fun recModeBps(rec: SizeRec): Long = when (parseMode) {
        "audio" -> rec.abps
        "video" -> rec.vbps
        else -> rec.vbps + rec.abps
    }

    fun itemBytes(it: ParseItem?): Long {
        val rec = effRec() ?: return 0
        val base = recModeBytes(rec)
        if (it != null && it.dur > 0 && rec.dur > 0 && it.dur != rec.dur) {
            val bps = recModeBps(rec)
            if (bps > 0) return it.dur * bps / 8
            return base * it.dur / rec.dur
        }
        return base
    }

    fun sizeLabel(qn: Int): String {
        val rec = sizes[qn] ?: return ""
        if (rec.loading) return "…"
        if (!rec.ok) return when (rec.need) {
            "drm" -> "受保护"
            "member" -> "需大会员"
            "login" -> "需登录"
            else -> "—"
        }
        val b = recModeBytes(rec)
        return if (b > 0) "约 ${fmtSz(b)}" else ""
    }

    fun selTotalBytes(): Long {
        val p = parsed ?: return 0
        return p.groups.flatMap { it.items }.filter { it.key in selKeys }.sumOf { max(0, itemBytes(it)) }
    }

    private fun buildName(p: ParseResult, it: ParseItem): String {
        val title = p.title
        val part = it.title
        if (part.isEmpty() || part == title) return title
        if (Regex("^P\\d").containsMatchIn(part)) return "$title $part"
        if (it.ep > 0) return "$title $part"
        return "$title - $part"
    }

    fun startDownload() {
        val p = parsed ?: return
        if (selKeys.isEmpty() || drm) return
        val arr = JSONArray()
        p.groups.flatMap { it.items }.filter { it.key in selKeys }.forEach { it ->
            val o = JSONObject()
            o.put("kind", it.kind.ifEmpty { p.kind })
            o.put("bvid", it.bvid)
            o.put("cid", it.cid)
            o.put("ep", it.ep)
            o.put("aid", it.aid)
            o.put("qn", cfg.qn)
            o.put("audioOnly", parseMode == "audio")
            o.put("videoOnly", parseMode == "video")
            o.put("codec", cfg.codec.ifEmpty { "auto" })
            o.put("danmaku", cfg.danmaku)
            o.put("danmakuMode", if (cfg.danmakuMode == "xml") "xml" else "burn")
            o.put("dmOpacity", normOpacity(cfg.dmOpacity))
            o.put("dmArea", normArea(cfg.dmArea))
            o.put("saveTreeUri", cfg.customTreeUri)
            o.put("saveDirLabel", cfg.customDirLabel)
            o.put("title", it.task.ifEmpty { buildName(p, it) })
            o.put("sub", it.sub.ifEmpty { p.title })
            arr.put(o)
        }
        val count = arr.length()
        if (count == 0) return
        activity.ensureNotifyPermission()
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                try { dm.add(arr, null) } catch (e: Exception) { "{\"ok\":false}" }
            }
            val ok = try { JSONObject(res).optBoolean("ok", false) } catch (e: Exception) { false }
            if (!ok) { toast("添加失败"); return@launch }
            activity.acquireWakeLock()
            toast("已加入 $count 个任务")
            selKeys = emptySet()
            goTab("tasks")
            scope.launch { delay(300); pollTasks() }
        }
    }

    // ---------------- 账号 ----------------
    fun openLogin() = activity.launchLogin()

    // 扫码登录：只显示二维码，轮询扫码状态；确认后写入 Cookie 并校验账号
    var qrVisible by mutableStateOf(false)
        private set
    var qrUrl by mutableStateOf("")
        private set
    var qrStatus by mutableStateOf("")
        private set
    var qrOk by mutableStateOf(false)
        private set
    var qrFailed by mutableStateOf(false)
        private set
    private var qrJob: Job? = null

    fun openQrLogin() {
        qrVisible = true
        startQrLogin()
    }

    fun closeQrLogin() {
        qrJob?.cancel()
        qrJob = null
        qrVisible = false
        qrUrl = ""
        qrStatus = ""
        qrOk = false
        qrFailed = false
    }

    fun startQrLogin() {
        qrJob?.cancel()
        qrUrl = ""
        qrOk = false
        qrFailed = false
        qrStatus = "正在获取二维码…"
        qrJob = scope.launch {
            val gen = withContext(Dispatchers.IO) {
                try { BiliApi.qrGenerate() } catch (e: Exception) {
                    JSONObject().put("ok", false).put("msg", e.message ?: "二维码获取失败")
                }
            }
            if (!gen.optBoolean("ok", false)) {
                qrFailed = true
                qrStatus = gen.optString("msg").ifEmpty { "二维码获取失败" }
                return@launch
            }
            val key = gen.optString("key")
            qrUrl = gen.optString("url")
            qrStatus = "请用 B 站 App 扫码"
            while (isActive) {
                delay(2000)
                val r = withContext(Dispatchers.IO) {
                    try { BiliApi.qrPoll(key) } catch (e: Exception) {
                        JSONObject().put("ok", false).put("code", -1).put("msg", e.message ?: "网络错误")
                    }
                }
                if (!r.optBoolean("ok", true)) {
                    qrFailed = true
                    qrStatus = r.optString("msg").ifEmpty { "二维码状态查询失败，点下面刷新" }
                    return@launch
                }
                when (r.optInt("code", -1)) {
                    86101 -> qrStatus = "请用 B 站 App 扫码"
                    86090 -> qrStatus = "已扫码，请在手机上确认登录"
                    86038 -> {
                        qrFailed = true
                        qrStatus = "二维码已失效，点下面刷新"
                        return@launch
                    }
                    0 -> {
                        qrStatus = "登录成功，正在校验账号…"
                        val cookie = r.optString("cookie")
                        val nav = withContext(Dispatchers.IO) {
                            val n = try {
                                BiliApi.cookie = cookie
                                BiliApi.nav()
                            } catch (e: Exception) { JSONObject() }
                            if (n.optBoolean("isLogin", false)) {
                                val f = n.optString("face")
                                val u = n.optString("uname")
                                dm.saveCookie(cookie, u, f)
                                if (f.isNotEmpty()) {
                                    try { AvatarCache.cache(activity, f) } catch (e: Exception) {}
                                }
                            }
                            n
                        }
                        if (nav.optBoolean("isLogin", false)) {
                            reloadConfig()
                            resetSizeProbe()
                            qrOk = true
                            qrStatus = "已登录" + (if (uname.isNotEmpty()) "：" + uname else "")
                            delay(700)
                            if (qrVisible) closeQrLogin()
                            toast("登录成功")
                        } else {
                            qrFailed = true
                            qrStatus = "登录校验失败，请重试"
                        }
                        return@launch
                    }
                    else -> {
                        val m = r.optString("msg")
                        qrFailed = true
                        qrStatus = m.ifEmpty { "二维码状态异常，点下面刷新" }
                        return@launch
                    }
                }
            }
        }
    }

    fun onLoginDone() {
        reloadConfig()
        resetSizeProbe()
        cacheAvatar()
        toast(if (isLogin) "登录成功" else "已退出登录")
    }

    fun logout() {
        dm.logout()
        reloadConfig()
        resetSizeProbe()
        toast("已退出登录")
    }

    fun askLogout() {
        confirm = ConfirmData(
            title = "退出登录？",
            desc = "退出后会清除本机保存的 Cookie 与账号信息；已下载的文件和任务不受影响。",
            okText = "退出登录",
            danger = true,
            onOk = { logout() },
        )
    }

    fun refreshUser(silent: Boolean = false) {
        scope.launch {
            val nav = withContext(Dispatchers.IO) {
                try { BiliApi.nav() } catch (e: Exception) { JSONObject() }
            }
            if (nav.optBoolean("isLogin", false)) {
                val f = nav.optString("face", "")
                val u = nav.optString("uname", "")
                withContext(Dispatchers.IO) {
                    dm.saveCookie(dm.cookie, u, f)
                    if (f.isNotEmpty()) {
                        try { AvatarCache.cache(activity, f) } catch (e: Exception) {}
                    }
                }
                reloadConfig()
                if (!silent) toast("已刷新")
            } else if (!silent) {
                reloadConfig()
                toast("登录已失效，请重新登录")
            }
        }
    }

    fun cacheAvatar() {
        if (!isLogin || face.isEmpty() || faceLocal.isNotEmpty()) return
        scope.launch {
            withContext(Dispatchers.IO) {
                try { AvatarCache.cache(activity, face) } catch (e: Exception) {}
            }
            reloadConfig()
        }
    }

    // ---------------- 我的内容 ----------------
    var mineKind by mutableStateOf("")
        private set
    var mineView by mutableStateOf("")
        private set
    var mineFolders by mutableStateOf<List<MineFolder>>(emptyList())
        private set
    var mineFolderId by mutableStateOf(0L)
        private set
    var mineFolderTitle by mutableStateOf("")
        private set
    var mineItems by mutableStateOf<List<MineItem>>(emptyList())
        private set
    var mineSel by mutableStateOf<Set<String>>(emptySet())
        private set
    var mineLoading by mutableStateOf(false)
        private set
    var mineError by mutableStateOf("")
        private set
    var mineHasMore by mutableStateOf(false)
        private set
    var mineMoreError by mutableStateOf(false)
        private set
    var mineTotal by mutableStateOf<Int?>(null)
        private set
    var mineSub by mutableStateOf("")
        private set
    private var minePn = 0
    private var mineGen = 0
    private var mineCursor: JSONObject? = null
    private val mineMap = HashSet<String>()
    private var mineLoadingMore = false

    val mineTitle: String get() = when (mineKind) { "fav" -> "收藏夹"; "later" -> "稍后再看"; "hist" -> "观看历史"; else -> "我的内容" }

    fun openMine(kind: String) {
        if (!isLogin) { toast("请先登录"); goTab("setting"); return }
        mineKind = kind
        mineView = if (kind == "fav") "folders" else "list"
        mineFolders = emptyList()
        mineFolderId = 0
        mineFolderTitle = ""
        mineItems = emptyList()
        mineMap.clear()
        mineSel = emptySet()
        minePn = 0
        mineHasMore = false
        mineCursor = null
        mineCursorMax = 0
        mineCursorViewAt = 0
        mineCursorBusiness = ""
        mineSub = mineTitle
        mineLoading = false
        mineError = ""
        mineMoreError = false
        mineLoadingMore = false
        mineTotal = null
        mineGen++
        page = SubPage.Mine(kind)
        if (kind == "fav") loadFolders() else if (kind == "later") loadLater() else loadHistory(true)
    }

    private fun handleMineAuth(r: JSONObject?): Boolean {
        if (r != null && r.optBoolean("login", false)) {
            toast("登录已失效，请重新登录")
            isLogin = false
            page = SubPage.None
            mineGen++
            goTab("setting")
            return true
        }
        return false
    }

    private fun loadFolders() {
        val gen = ++mineGen
        mineView = "folders"
        mineLoading = true
        mineError = ""
        scope.launch {
            val r = withContext(Dispatchers.IO) { try { BiliApi.favFolders() } catch (e: Exception) { JSONObject() } }
            if (gen != mineGen) return@launch
            if (handleMineAuth(r)) return@launch
            mineLoading = false
            if (!r.optBoolean("ok", false)) { mineError = r.optString("msg", "收藏夹加载失败").ifEmpty { "收藏夹加载失败" }; return@launch }
            mineFolders = parseFolders(r)
        }
    }

    fun mineRetry() {
        when {
            mineKind == "fav" && mineView == "folders" -> loadFolders()
            mineKind == "fav" -> loadFavItems(true)
            mineKind == "later" -> loadLater()
            else -> loadHistory(true)
        }
    }

    fun openFolder(f: MineFolder) {
        mineFolderId = f.id
        mineFolderTitle = f.title
        mineSub = f.title
        mineView = "items"
        mineSel = emptySet()
        mineItems = emptyList()
        mineMap.clear()
        minePn = 0
        mineHasMore = true
        mineLoadingMore = false
        mineMoreError = false
        loadFavItems(true)
    }

    private fun resetListShell() {
        mineError = ""
        mineHasMore = true
        mineMoreError = false
        mineTotal = null
    }

    private fun loadFavItems(reset: Boolean) {
        if (mineLoadingMore) return
        if (!reset && !mineHasMore) return
        if (reset) {
            mineGen++
            minePn = 0
            mineHasMore = true
            mineItems = emptyList()
            mineMap.clear()
            mineSel = emptySet()
            mineError = ""
            mineMoreError = false
            mineLoading = true
        }
        val gen = mineGen
        val next = minePn + 1
        mineLoadingMore = true
        if (!reset) mineMoreError = false
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                try { BiliApi.favItems(mineFolderId, next) } catch (e: Exception) { JSONObject() }
            }
            if (gen != mineGen) return@launch
            mineLoadingMore = false
            if (handleMineAuth(r)) return@launch
            if (!r.optBoolean("ok", false)) {
                if (next == 1) { mineLoading = false; mineError = r.optString("msg", "收藏夹加载失败").ifEmpty { "收藏夹加载失败" } }
                else mineMoreError = true
                return@launch
            }
            mineLoading = false
            minePn = next
            mineHasMore = r.optBoolean("hasMore", false)
            if (r.optString("title", "").isNotEmpty()) { mineFolderTitle = r.optString("title"); mineSub = mineFolderTitle }
            if (next == 1) mineTotal = if (r.has("total")) r.optInt("total", 0) else (r.optJSONArray("items")?.length() ?: 0)
            appendMineItems(parseMineItems(r.optJSONArray("items")))
        }
    }

    private fun appendMineItems(newItems: List<MineItem>) {
        val out = mineItems.toMutableList()
        newItems.forEach { it ->
            if (mineMap.add(it.key)) out.add(it)
        }
        mineItems = out
    }

    private fun loadLater() {
        val gen = ++mineGen
        mineLoading = true
        mineError = ""
        mineItems = emptyList()
        mineMap.clear()
        mineSel = emptySet()
        mineHasMore = false
        mineMoreError = false
        scope.launch {
            val r = withContext(Dispatchers.IO) { try { BiliApi.watchLater() } catch (e: Exception) { JSONObject() } }
            if (gen != mineGen) return@launch
            if (handleMineAuth(r)) return@launch
            mineLoading = false
            if (!r.optBoolean("ok", false)) { mineError = r.optString("msg", "稍后再看加载失败").ifEmpty { "稍后再看加载失败" }; return@launch }
            appendMineItems(parseMineItems(r.optJSONArray("items")))
        }
    }

    private var mineCursorMax = 0L
    private var mineCursorViewAt = 0L
    private var mineCursorBusiness = ""

    private fun loadHistory(reset: Boolean) {
        if (mineLoadingMore) return
        if (!reset && !mineHasMore) return
        if (reset) {
            mineGen++
            mineItems = emptyList()
            mineMap.clear()
            mineSel = emptySet()
            mineCursor = null
            mineCursorMax = 0
            mineCursorViewAt = 0
            mineCursorBusiness = ""
            mineHasMore = true
            mineError = ""
            mineMoreError = false
            mineLoading = true
        }
        val gen = mineGen
        mineLoadingMore = true
        if (!reset) mineMoreError = false
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                try { BiliApi.history(mineCursorMax, mineCursorViewAt, mineCursorBusiness) } catch (e: Exception) { JSONObject() }
            }
            if (gen != mineGen) return@launch
            mineLoadingMore = false
            if (handleMineAuth(r)) return@launch
            if (!r.optBoolean("ok", false)) {
                if (mineItems.isEmpty()) { mineLoading = false; mineError = r.optString("msg", "观看历史加载失败").ifEmpty { "观看历史加载失败" } }
                else mineMoreError = true
                return@launch
            }
            mineLoading = false
            r.optJSONObject("cursor")?.let {
                mineCursor = it
                mineCursorMax = it.optLong("max", 0)
                mineCursorViewAt = it.optLong("viewAt", 0)
                mineCursorBusiness = it.optString("business", "")
            }
            mineHasMore = r.optBoolean("hasMore", false)
            appendMineItems(parseMineItems(r.optJSONArray("items")))
        }
    }

    fun mineLoadMore() {
        if (mineLoading || mineLoadingMore) return
        when {
            mineKind == "fav" && mineView == "items" && mineHasMore -> loadFavItems(false)
            mineKind == "hist" && mineHasMore -> loadHistory(false)
        }
    }

    fun toggleMineSel(it: MineItem) {
        if (it.dead) { toast("该视频已失效"); return }
        mineSel = if (it.key in mineSel) mineSel - it.key else mineSel + it.key
    }

    fun mineSelectAll() {
        val live = mineItems.filter { !it.dead }
        if (live.isEmpty()) return
        val allOn = live.all { it.key in mineSel }
        mineSel = if (allOn) emptySet() else live.map { it.key }.toSet()
    }

    fun mineStart() {
        if (mineSel.isEmpty()) return
        val picked = mineItems.filter { it.key in mineSel }
        if (picked.isEmpty()) return
        val source = mineSub.ifEmpty { mineTitle }
        scope.launch {
            // 收藏夹列表不带 cid：先给第一条补上 cid，后面才能拉清晰度和体积
            var first = picked[0]
            if (first.kind == "video" && first.cid == 0L && first.bvid.isNotEmpty()) {
                val cid = withContext(Dispatchers.IO) {
                    try { BiliApi.resolveCid(first.bvid) } catch (e: Exception) { 0L }
                }
                if (cid > 0) first = first.copy(cid = cid)
            }
            val items = picked.mapIndexed { i, it ->
                val cur = if (i == 0) first else it
                ParseItem(
                    kind = cur.kind.ifEmpty { "video" },
                    bvid = cur.bvid, cid = cur.cid, ep = cur.ep, aid = cur.aid,
                    title = cur.title.ifEmpty { "未命名视频" },
                    dur = cur.dur,
                    task = cur.title.ifEmpty { "未命名视频" },
                    sub = cur.title.ifEmpty { "未命名视频" },
                    cover = cur.cover, owner = cur.owner,
                )
            }
            val seen = HashSet<String>()
            val uniq = items.filter { seen.add(it.key) }
            val f = uniq[0]
            val res = ParseResult(
                kind = f.kind,
                title = if (uniq.size == 1) f.title else "已选 ${uniq.size} 个视频",
                owner = if (uniq.size == 1) ((if (f.owner.isNotEmpty()) f.owner + " · " else "") + source) else source,
                cover = f.cover,
                bvid = f.bvid,
                ep = f.ep,
                groups = listOf(com.evilflower.bilisave.data.ParseGroup("已选视频 (${uniq.size})", uniq)),
                count = uniq.size,
            )
            parseSeq++
            parsed = res
            selKeys = uniq.map { it.key }.toSet()
            parseMode = if (cfg.mode == "video" || cfg.mode == "audio") cfg.mode else "both"
            qnList = null
            sizes = emptyMap()
            qualDrm = false
            sizeCache.clear()
            mineSel = emptySet()
            page = SubPage.None
            goTab("parse")
            parseScrollTopTick++
            probeQualities(parseSeq)
        }
    }

    // ---------------- 自定义下载 ----------------
    var cdlUrl by mutableStateOf("")
    var cdlName by mutableStateOf("")
    var cdlBusy by mutableStateOf(false)
        private set

    fun startCustomDownload() {
        val url = cdlUrl.trim()
        val name = cdlName.trim()
        if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(url)) {
            toast("请输入 http/https 开头的下载链接")
            return
        }
        if (cdlBusy) return
        cdlBusy = true
        activity.ensureNotifyPermission()
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                try { dm.addUrl(url, name) } catch (e: Exception) { "{\"ok\":false}" }
            }
            cdlBusy = false
            val o = try { JSONObject(res) } catch (e: Exception) { JSONObject() }
            if (!o.optBoolean("ok", false)) {
                toast(o.optString("msg", "添加失败").ifEmpty { "添加失败" })
                return@launch
            }
            activity.acquireWakeLock()
            cdlUrl = ""
            cdlName = ""
            page = SubPage.None
            toast("已开始下载")
            goTab("tasks")
            scope.launch { delay(250); pollTasks() }
        }
    }

    // ---------------- 检查更新 ----------------
    var updTip by mutableStateOf("自动检测")
        private set
    var updState by mutableStateOf("")
        private set
    var updSource by mutableStateOf("")
        private set
    var updChecking by mutableStateOf(false)
        private set
    var updDialog by mutableStateOf<UpdateInfo?>(null)
        private set
    var updDownloading by mutableStateOf(false)
        private set
    var updProgressDone by mutableStateOf(0L)
        private set
    var updProgressTotal by mutableStateOf(0L)
        private set
    var updProgText by mutableStateOf("")
        private set
    var updDownloadedName by mutableStateOf("")
        private set
    var updFailed by mutableStateOf(false)
        private set

    fun resetUpdateStatusText() {
        val v = verLabel(version)
        updTip = when {
            !cfg.updNoAuto -> "自动检测"
            cfg.updNoMinor -> "仅跳小版本"
            else -> "手动检查"
        }
        updState = when {
            !cfg.updNoAuto -> "当前版本 $v · 每次启动自动检查 GitHub 上的新版本"
            cfg.updNoMinor -> "当前版本 $v · 不提示小版本更新（中版本 / 大版本照常接收）"
            else -> "当前版本 $v · 已关闭自动检查更新"
        }
        updSource = ""
    }

    fun checkUpdate(auto: Boolean) {
        if (!auto) {
            if (updChecking) return
            updChecking = true
        } else {
            updChecking = true
        }
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                try { UpdateChecker.check(activity, !auto) } catch (e: Exception) { JSONObject() }
            }
            updChecking = false
            val ok = r.optBoolean("ok", false)
            if (auto) {
                if (ok) applyUpdateResult(r)
            } else {
                if (!ok) {
                    toast(r.optString("msg", "检查更新失败").ifEmpty { "检查更新失败" })
                } else {
                    applyUpdateResult(r)
                    if (!r.optBoolean("hasUpdate", false)) {
                        if (r.optBoolean("dev", false)) toast("当前为内部开发版，无需更新")
                        else toast("已是最新版本 " + verLabel(r.optString("latest", r.optString("current", ""))))
                    }
                }
            }
            flushPendingClip()
        }
    }

    private fun applyUpdateResult(r: JSONObject) {
        val cur = verLabel(r.optString("current", ""))
        val src = when (r.optString("source", "")) {
            "server" -> "更新服务器"; "github" -> "GitHub"; else -> ""
        }
        updSource = src
        if (r.optBoolean("smallSkipped", false)) {
            updTip = "仅跳小版本"
            updState = "当前版本 $cur · 已跳过小版本更新 " + verLabel(r.optString("latest", ""))
            return
        }
        if (r.optBoolean("hasUpdate", false)) {
            updTip = "有新版本"
            updState = "发现新版本 " + verLabel(r.optString("latest", "")) + "（当前 $cur）"
            updDialog = UpdateInfo(
                current = r.optString("current", ""),
                latest = r.optString("latest", ""),
                name = r.optString("name", ""),
                notes = r.optString("notes", ""),
                url = r.optString("url", ""),
                apk = r.optString("apk", ""),
                publishedAt = r.optString("publishedAt", ""),
                dev = r.optBoolean("dev", false),
                source = r.optString("source", ""),
            )
            updDownloading = false
            updFailed = false
            updDownloadedName = ""
            updProgText = ""
            updProgressDone = 0
            updProgressTotal = 0
        } else {
            updTip = "自动检测"
            updState = "当前版本 $cur · 已是最新"
        }
    }

    fun dismissUpdateDialog() {
        updDialog = null
        flushPendingClip()
    }

    fun updSkip() {
        val info = updDialog ?: return
        if (info.latest.isNotEmpty()) UpdateChecker.skip(activity, info.latest)
        val v = verLabel(info.latest)
        updDialog = null
        updTip = "自动检测"
        val cur = verLabel(info.current.ifEmpty { version })
        updState = "当前版本 $cur · 已是最新"
        toast("已忽略 " + v.ifEmpty { "此版本" })
        flushPendingClip()
    }

    fun updDownloadClick() {
        val info = updDialog ?: return
        if (updDownloadedName.isNotEmpty()) { installUpdate(); return }
        if (updDownloading) return
        val apkUrl = info.apk.ifEmpty { info.url }
        if (apkUrl.isEmpty()) { toast("没有可用的下载地址"); return }
        val latest = info.latest.ifEmpty { "new" }
        val fn = "bili-saver-" + latest.replace(Regex("[^0-9A-Za-z._-]"), "_") + ".apk"
        val fb = "http://47.104.82.215/bili-saver/$fn"
        updDownloading = true
        updFailed = false
        updDownloadedName = ""
        updProgressDone = 0
        updProgressTotal = 0
        updProgText = "正在连接下载源…"
        scope.launch {
            val r = withContext(Dispatchers.IO) { downloadUpdateFiles(apkUrl, if (apkUrl == fb) "" else fb, fn) }
            updDownloading = false
            if (!r.ok) {
                updFailed = true
                updProgText = "下载失败：" + r.msg
                toast("更新包下载失败")
                return@launch
            }
            updDownloadedName = r.name
            updProgressDone = r.bytes
            updProgressTotal = r.bytes
            updProgText = "下载完成（${size(r.bytes)}），正在打开系统安装器…"
            installUpdate()
        }
    }

    private class DlResult(val ok: Boolean, val msg: String = "", val name: String = "", val bytes: Long = 0)

    private fun updateDir(): File {
        val d = File(activity.cacheDir, "update")
        if (!d.isDirectory) d.mkdirs()
        return d
    }

    private fun downloadUpdateFiles(apkUrl: String, fallback: String, fn: String): DlResult {
        val dir = updateDir()
        val out = File(dir, fn)
        val tmp = File(dir, "$fn.part")
        dir.listFiles()?.forEach { o ->
            if (o.name != fn && o.name != "$fn.part") o.delete()
        }
        var lastMsg = "下载失败"
        val urls = listOf(fallback, apkUrl).filter { it.isNotEmpty() }
        for (u in urls) {
            try {
                downloadUpdateFile(u, tmp)
                if (out.exists()) out.delete()
                if (!tmp.renameTo(out)) throw Exception("保存安装包失败")
                AppLog.i("UpdateDl", "更新包下载完成 $fn (${out.length()} B)")
                return DlResult(true, name = fn, bytes = out.length())
            } catch (e: Exception) {
                lastMsg = e.message ?: e.javaClass.simpleName
                AppLog.w("UpdateDl", "下载失败: $lastMsg")
            }
        }
        return DlResult(false, msg = lastMsg)
    }

    private fun downloadUpdateFile(url: String, tmp: File) {
        var have = if (tmp.isFile) tmp.length() else 0L
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "bili-saver/" + UpdateChecker.currentVersion(activity))
        c.setRequestProperty("Accept", "*/*")
        if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
        val code = c.responseCode
        val append: Boolean
        if (code == 206 && have > 0) append = true
        else if (code == 200) { append = false; have = 0 } else { c.disconnect(); throw Exception("HTTP $code") }
        val clen = c.contentLengthLong
        val all = if (clen > 0) (if (append) have + clen else clen) else 0L
        val ins: InputStream = c.inputStream
        var done = if (append) have else 0L
        var lastNotify = 0L
        try {
            FileOutputStream(tmp, append).use { fos ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    fos.write(buf, 0, n)
                    done += n
                    val now = System.currentTimeMillis()
                    if (now - lastNotify > 180) {
                        lastNotify = now
                        updProgressDone = done
                        updProgressTotal = all
                        updProgText = if (all > 0) "正在下载… ${size(done)} / ${size(all)}（${min(100, (done * 100 / all).toInt())}%）"
                        else "正在下载… ${size(done)}"
                    }
                }
                fos.flush()
            }
        } finally {
            try { ins.close() } catch (e: Exception) {}
            c.disconnect()
        }
        if (all > 0 && done < all) throw Exception("下载未完成")
        updProgressDone = done
        updProgressTotal = if (all > 0) all else done
    }

    fun installUpdate() {
        val fn = updDownloadedName
        if (fn.isEmpty()) return
        val f = File(updateDir(), fn)
        if (!f.isFile || f.length() == 0L) {
            updProgText = "安装包不存在，请重新下载"
            updDownloadedName = ""
            return
        }
        try {
            if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
                val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.packageName))
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                activity.startActivity(i)
                updProgText = "请先在系统设置中允许「安装未知应用」，回来后点「安装更新」"
                toast("请允许安装未知应用")
                return
            }
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(Uri.parse("content://" + UpdateProvider.AUTHORITY + "/" + fn), "application/vnd.android.package-archive")
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            activity.startActivity(i)
            AppLog.i("UpdateDl", "已启动系统安装器 $fn (${f.length()} B)")
            updProgText = "已打开系统安装器，请按系统提示完成安装"
        } catch (e: Exception) {
            updProgText = "无法启动系统安装器"
            toast("无法启动系统安装器")
        }
    }

    // ---------------- 剪贴板 / 分享 ----------------
    private var lastClipText = ""
    private var pendingClip: String? = null
    private var ignoreClipboardUntil = 0L

    fun onClipboardText(text: String?) {
        if (text == null) return
        if (System.currentTimeMillis() < ignoreClipboardUntil) return
        val s = text.trim()
        if (s.isEmpty() || s.length > 2000 || s == lastClipText) return
        lastClipText = s
        val link = extractBiliLink(s) ?: return
        if (link == urlInput.trim()) return
        if (updDialog != null || updChecking) { pendingClip = link; return }
        clipAsk = link
    }

    fun acceptClip() {
        val l = clipAsk ?: return
        clipAsk = null
        doParse(l)
    }

    fun dismissClip() { clipAsk = null }

    private fun flushPendingClip() {
        val l = pendingClip ?: return
        pendingClip = null
        if (clipAsk == null && updDialog == null) clipAsk = l
    }

    fun handleShared(text: String?) {
        val s = (text ?: "").trim()
        if (s.isEmpty()) return
        ignoreClipboardUntil = System.currentTimeMillis() + 2500
        val m = Regex("https?://[^\\s，。]+").find(s)
        urlInput = m?.value ?: s
        doParse(urlInput)
    }

    private fun extractBiliLink(text: String): String? {
        val s = text.trim()
        if (s.isEmpty()) return null
        Regex("https?://[A-Za-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]+").find(s)?.let { m ->
            if (Regex("(bilibili\\.com|b23\\.tv|bili2233\\.cn)", RegexOption.IGNORE_CASE).containsMatchIn(m.value)) return m.value
        }
        Regex("(?:www\\.)?(?:bilibili\\.com|b23\\.tv|bili2233\\.cn)/[^\\s\\u4e00-\\u9fa5]+", RegexOption.IGNORE_CASE).find(s)?.let {
            return "https://" + it.value
        }
        Regex("\\b(BV[0-9A-Za-z]{10})\\b").find(s)?.let { return it.groupValues[1] }
        Regex("\\b(av\\d{3,})\\b", RegexOption.IGNORE_CASE).find(s)?.let { return it.groupValues[1] }
        return null
    }

    // ---------------- 一言 / tips ----------------
    var quote by mutableStateOf(Quote("生活明朗，万物可爱。", "网络", "一言"))
        private set
    var quoteBusy by mutableStateOf(false)
        private set
    private var quotePending = false
    private var quoteReqAt = 0L

    private val fallbackQuotes = listOf(
        Quote("生活明朗，万物可爱。", "网络"), Quote("念念不忘，必有回响。", "李叔同"),
        Quote("凡是过往，皆为序章。", "莎士比亚"), Quote("去发光，而不是被照亮。", "网络"),
        Quote("慢慢来，比较快。", "民谚"), Quote("心有山海，静而无边。", "网络"),
        Quote("不忘初心，方得始终。", "华严经"), Quote("愿你出走半生，归来仍是少年。", "网络"),
        Quote("星光不问赶路人，时光不负有心人。", "网络"), Quote("知足且上进，温柔而坚定。", "网络"),
    )

    val tips: List<String> = listOf(
        "在正式版 1.4.2 及以后，本项目可以作为通用下载器使用：设置 → 下载 → 自定义下载，粘贴任意 http/https 直链即可",
        "剪贴板里复制了 B 站链接，回到应用会弹窗询问是否下载，不用手动粘贴",
        "登录后，「我的内容」里可以直接下载收藏夹、稍后再看和观看历史",
        "下载中断或取消后，点「重试」会从断点继续，不用从头再下",
        "「仅下载音频」会保存为 .m4a，切换开关时预估大小也会跟着变",
        "想把弹幕和视频一起保存，在解析页打开「同时下载弹幕」开关即可",
        "想把弹幕直接压进画面：打开「同时下载弹幕」即可，默认「合成到视频内」（会重新编码为 H.264，耗时更长）",
        "下载好的文件都在手机的 Download/bili-saver 目录下",
        "从 B 站 App 分享到 bili-saver，可以直接带入视频链接",
        "网络不好时，在设置里把单任务线程数调小一点会更稳",
        "遇到问题可在「设置 → 日志与反馈」导出最近 24 小时的日志",
        "「视频编码」默认 H.264 兼容性最好；同清晰度想更小体积可在设置里选 H.265 或 AV1",
        "设置里可把默认下载内容改成「仅视频」：不下音轨、不合并，长视频更快出片",
        "合成弹幕时，在解析页「弹幕处理」下方拖动滑条可调节弹幕不透明度，想让画面清爽一点调到 50% 左右即可",
        "解析页的「视频编码」可以直接切换 H.264 / H.265 / AV1，和设置里的默认值同步，切完体积预估会按新编码重算",
        "合成弹幕时可在解析页调节「弹幕显示区域」（10% / 25% / 50% / 75% / 100%，默认 50%），区域越小越不挡画面",
        "设置 → 检查更新下方可开启「不再自动检查更新」；再开「仅不再接收小版本更新」只跳过末位小版本更新（如 1.5.1 → 1.5.2），1.5.x → 1.6.x 这类中版本更新照常提示，手动检查不受影响",
        "底栏是 BiliNext 同款液态玻璃，按住会像水滴一样蓄力放大，直接左右拖动即可切换页面",
    )

    private fun pickTip(except: String): String {
        val arr = tips.filter { it != except }
        return arr.getOrNull(Random.nextInt(max(1, arr.size))) ?: tips[0]
    }

    private fun loadQuoteCache(): List<Pair<String, String>> {
        return try {
            val arr = JSONArray(prefs.getString("bilisave_quotes", "[]") ?: "[]")
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val t = o.optString("t", "")
                if (t.isEmpty()) null else t to o.optString("f", "一言")
            }
        } catch (e: Exception) { emptyList() }
    }

    private fun saveQuoteCache(items: List<Pair<String, String>>) {
        val arr = JSONArray()
        items.take(12).forEach {
            arr.put(JSONObject().put("t", it.first).put("f", it.second))
        }
        prefs.edit().putString("bilisave_quotes", arr.toString()).apply()
    }

    private fun showQuoteFallback(except: String) {
        val c = loadQuoteCache()
        if (c.isNotEmpty()) {
            var pick = c[Random.nextInt(c.size)]
            var tries = 0
            while (c.size > 1 && pick.first == except && tries++ < 6) pick = c[Random.nextInt(c.size)]
            quote = Quote(pick.first, pick.second, "一言")
            return
        }
        val arr = fallbackQuotes.filter { it.text != except }
        quote = arr.getOrNull(Random.nextInt(max(1, arr.size))) ?: fallbackQuotes[0]
    }

    private fun quoteLabel(r: JSONObject): String {
        fun part(k: String): String {
            val v = r.optString(k, "").trim()
            return if (v == "null" || v == "undefined") "" else v
        }
        val who = part("who"); val from = part("from")
        return when {
            who.isNotEmpty() && from.isNotEmpty() -> "$who《$from》"
            from.isNotEmpty() -> "《$from》"
            who.isNotEmpty() -> who
            else -> "一言"
        }
    }

    private fun applyQuoteResult(r: JSONObject): Boolean {
        if (!r.optBoolean("ok", false)) return false
        val t = r.optString("text", "").trim()
        if (t.isEmpty()) return false
        val label = quoteLabel(r)
        quote = Quote(t, label, "一言")
        val c = loadQuoteCache().filter { it.first != t }
        saveQuoteCache(listOf(t to label) + c)
        return true
    }

    private fun loadQuoteInitial() {
        if (Random.nextDouble() < 0.3) {
            quote = Quote(pickTip(quote.text), "bili-saver", "tips")
            return
        }
        showQuoteFallback(quote.text)
        scope.launch {
            quoteReqAt = System.currentTimeMillis()
            val r = withContext(Dispatchers.IO) { try { Hitokoto.fetch() } catch (e: Exception) { JSONObject() } }
            applyQuoteResult(r)
        }
    }

    fun nextQuote() {
        if (quoteBusy) { quotePending = true; return }
        quoteBusy = true
        quotePending = false
        val started = System.currentTimeMillis()
        scope.launch {
            val waitMin = max(0L, 500 - (System.currentTimeMillis() - quoteReqAt))
            if (waitMin > 0) delay(waitMin)
            quoteReqAt = System.currentTimeMillis()
            if (Random.nextDouble() < 0.3) {
                val tip = Quote(pickTip(quote.text), "bili-saver", "tips")
                val el = System.currentTimeMillis() - started
                if (el < 500) delay(500 - el)
                quote = tip
            } else {
                val r = withContext(Dispatchers.IO) { try { Hitokoto.fetch() } catch (e: Exception) { JSONObject() } }
                val el = System.currentTimeMillis() - started
                if (el < 500) delay(500 - el)
                if (!applyQuoteResult(r)) showQuoteFallback(quote.text)
            }
            if (quotePending) { startNextQuoteRefresh(); return@launch }
            quoteBusy = false
        }
    }

    private fun startNextQuoteRefresh() {
        quoteBusy = false
        nextQuote()
    }

    // ---------------- 日志导出 ----------------
    var logExporting by mutableStateOf(false)
        private set
    var logResult by mutableStateOf<String?>(null)
        private set
    var logResultError by mutableStateOf(false)
        private set

    fun exportLogs() {
        if (logExporting) return
        logExporting = true
        scope.launch {
            val res = withContext(Dispatchers.IO) { try { AppLog.exportZip(activity) } catch (e: Exception) { JSONObject() } }
            logExporting = false
            if (res.optBoolean("ok", false)) {
                val name = res.optString("name", "")
                val path = res.optString("path", "")
                val dir = path.replace(Regex("[^/\\\\]+$"), "")
                logResult = "已导出：$name\n位置：$dir\n大小：${size(res.optLong("bytes", 0))} · ${res.optInt("lines", 0)} 行日志"
                logResultError = false
                toast("日志已导出")
            } else {
                logResult = "导出失败：" + res.optString("msg", "未知错误").ifEmpty { "未知错误" }
                logResultError = true
                toast("日志导出失败")
            }
        }
    }

    // ---------------- 外部链接 / 打开分享 ----------------
    fun openUrl(url: String) {
        try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            activity.startActivity(i)
        } catch (e: Exception) {
            toast("没有可打开链接的应用")
        }
    }

    private fun mimeFromName(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot > 0 && dot < name.length - 1) {
            val ext = name.substring(dot + 1).lowercase()
            try {
                val m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                if (!m.isNullOrEmpty()) return m
            } catch (e: Exception) {}
        }
        return "*/*"
    }

    private fun mimeOf(u: Uri, name: String): String {
        var mime: String? = null
        try {
            if ("content" == u.scheme) mime = activity.contentResolver.getType(u)
        } catch (e: Exception) {}
        if (mime.isNullOrEmpty()) mime = mimeFromName(if (name.isNotEmpty()) name else u.toString())
        return mime
    }

    fun openFile(uri: String, name: String) {
        if (uri.isEmpty()) return
        try {
            val u = Uri.parse(uri)
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(u, mimeOf(u, name))
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            activity.startActivity(i)
        } catch (e: Exception) {
            toast("没有能打开它的应用")
        }
    }

    fun shareFile(uri: String, name: String) {
        if (uri.isEmpty()) return
        try {
            val u = Uri.parse(uri)
            val i = Intent(Intent.ACTION_SEND)
            i.type = mimeOf(u, name)
            i.putExtra(Intent.EXTRA_STREAM, u)
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            activity.startActivity(Intent.createChooser(i, name))
        } catch (e: Exception) {
            toast("分享失败")
        }
    }

    companion object {
        val QN_ORDER = listOf(127, 126, 125, 120, 116, 112, 80, 74, 64, 32, 16)
        fun normOpacity(v: Int): Int = if (v <= 0) 100 else v.coerceIn(10, 100)
        fun normArea(v: Int): Int = if (v == 10 || v == 25 || v == 75 || v == 100) v else 50
        fun effCodec(c: String?): String = if (c == "hevc" || c == "av1") c else "avc"
    }
}
