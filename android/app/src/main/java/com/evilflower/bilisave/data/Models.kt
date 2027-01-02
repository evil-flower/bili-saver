package com.evilflower.bilisave.data

import org.json.JSONArray
import org.json.JSONObject

/** 解析结果里的一集 / 一个分 P。 */
data class ParseItem(
    val kind: String = "video",
    val bvid: String = "",
    val cid: Long = 0,
    val ep: Long = 0,
    val aid: Long = 0,
    val title: String = "",
    val dur: Long = 0,
    val badge: String = "",
    val cur: Boolean = false,
    val task: String = "",
    val sub: String = "",
    val cover: String = "",
    val owner: String = "",
) {
    val key: String get() = "$bvid|$cid|$ep"
}

data class ParseGroup(val name: String = "", val items: List<ParseItem> = emptyList())

data class ParseResult(
    val kind: String = "video",
    val title: String = "",
    val owner: String = "",
    val cover: String = "",
    val bvid: String = "",
    val ep: Long = 0,
    val groups: List<ParseGroup> = emptyList(),
    val count: Int = 0,
)

/** 某个清晰度的体积估算（loading / ok / need=drm|member|login / 其它失败）。 */
data class SizeRec(
    val loading: Boolean = false,
    val ok: Boolean = false,
    val bytes: Long = 0,
    val abytes: Long = 0,
    val vbytes: Long = 0,
    val vbps: Long = 0,
    val abps: Long = 0,
    val dur: Long = 0,
    val drm: Boolean = false,
    val need: String = "",
)

data class QnItem(val qn: Int, val name: String)

data class TaskUi(
    val id: String,
    val name: String,
    val sub: String,
    val bvid: String,
    val cid: Long,
    val kind: String,
    val status: String,
    val statusText: String,
    val quality: String,
    val error: String,
    val note: String,
    val path: String,
    val uri: String,
    val done: Long,
    val total: Long,
    val speed: Long,
    val progress: Double,
    val audioOnly: Boolean,
    val videoOnly: Boolean,
    val mergePct: Int,
    val stage: String,
) {
    val active: Boolean get() = status == "wait" || status == "parse" || status == "download" || status == "merge"
    val finishedLike: Boolean get() = status == "done" || status == "error" || status == "cancel"
}

data class SavedDir(val uri: String, val label: String)

data class Cfg(
    val threads: Int = 8,
    val maxTask: Int = 2,
    val qn: Int = 80,
    val danmaku: Boolean = false,
    val autoSave: Boolean = true,
    val customTreeUri: String = "",
    val customDirLabel: String = "",
    val recentDirs: List<SavedDir> = emptyList(),
    val codec: String = "auto",
    val mode: String = "both",
    val danmakuMode: String = "burn",
    val dmOpacity: Int = 100,
    val dmArea: Int = 50,
    val updNoAuto: Boolean = false,
    val updNoMinor: Boolean = false,
)

data class MineItem(
    val kind: String = "video",
    val bvid: String = "",
    val cid: Long = 0,
    val ep: Long = 0,
    val aid: Long = 0,
    val title: String = "",
    val cover: String = "",
    val dur: Long = 0,
    val owner: String = "",
    val play: Long = 0,
    val page: Int = 1,
    val progress: Long = 0,
    val dead: Boolean = false,
) {
    val key: String get() = "$bvid|$cid|$ep|$aid"
}

data class MineFolder(val id: Long, val title: String, val count: Int)

data class Quote(val text: String, val from: String, val tag: String = "一言")

data class UpdateInfo(
    val current: String = "",
    val latest: String = "",
    val name: String = "",
    val notes: String = "",
    val url: String = "",
    val apk: String = "",
    val publishedAt: String = "",
    val dev: Boolean = false,
    val source: String = "",
)

fun parseResult(o: JSONObject): ParseResult {
    val groups = mutableListOf<ParseGroup>()
    val gj = o.optJSONArray("groups") ?: JSONArray()
    for (gi in 0 until gj.length()) {
        val g = gj.optJSONObject(gi) ?: continue
        val items = mutableListOf<ParseItem>()
        val ij = g.optJSONArray("items") ?: JSONArray()
        for (ii in 0 until ij.length()) {
            val it = ij.optJSONObject(ii) ?: continue
            items.add(
                ParseItem(
                    kind = it.optString("kind", "video"),
                    bvid = it.optString("bvid", ""),
                    cid = it.optLong("cid", 0),
                    ep = it.optLong("ep", 0),
                    aid = it.optLong("aid", 0),
                    title = it.optString("title", ""),
                    dur = it.optLong("dur", 0),
                    badge = it.optString("badge", ""),
                    cur = it.optBoolean("cur", false),
                    task = it.optString("task", ""),
                    sub = it.optString("sub", ""),
                    cover = it.optString("cover", ""),
                    owner = it.optString("owner", ""),
                )
            )
        }
        groups.add(ParseGroup(g.optString("name", ""), items))
    }
    return ParseResult(
        kind = o.optString("kind", "video"),
        title = o.optString("title", ""),
        owner = o.optString("owner", ""),
        cover = o.optString("cover", ""),
        bvid = o.optString("bvid", ""),
        ep = o.optLong("ep", 0),
        groups = groups,
        count = o.optInt("count", 0),
    )
}

fun parseQnItems(o: JSONObject): List<QnItem> {
    val out = mutableListOf<QnItem>()
    val arr = o.optJSONArray("items") ?: return out
    for (i in 0 until arr.length()) {
        val it = arr.optJSONObject(i) ?: continue
        out.add(QnItem(it.optInt("qn", 0), it.optString("name", "")))
    }
    return out
}

fun parseSizeRec(res: JSONObject?, reqQn: Int, isLogin: Boolean): SizeRec {
    if (res == null) return SizeRec(ok = false)
    if (!res.optBoolean("ok", false)) {
        val m = res.optString("msg", "")
        return when {
            res.optBoolean("drm", false) || m.contains("DRM") -> SizeRec(ok = false, drm = true, need = "drm")
            m.contains("10403") || m.contains("大会员") || m.contains("会员") -> SizeRec(ok = false, need = "member")
            m.contains("登录") -> SizeRec(ok = false, need = "login")
            else -> SizeRec(ok = false)
        }
    }
    val rqn = res.optInt("qn", 0)
    if (reqQn > 0 && rqn > 0 && rqn < reqQn) {
        return SizeRec(ok = false, need = if (isLogin) "member" else "login")
    }
    return SizeRec(
        ok = true,
        bytes = res.optLong("bytes", 0),
        abytes = if (res.has("abytes") && !res.isNull("abytes")) res.optLong("abytes", 0) else res.optLong("aBytes", 0),
        vbytes = if (res.has("vbytes") && !res.isNull("vbytes")) res.optLong("vbytes", 0) else res.optLong("vBytes", 0),
        vbps = res.optLong("vbps", 0),
        abps = res.optLong("abps", 0),
        dur = res.optLong("dur", 0),
        drm = res.optBoolean("drm", false),
    )
}

fun parseTasks(json: String): List<TaskUi> {
    val arr = try {
        JSONArray(json)
    } catch (e: Exception) {
        return emptyList()
    }
    val out = ArrayList<TaskUi>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        out.add(
            TaskUi(
                id = o.optString("id", ""),
                name = o.optString("name", ""),
                sub = o.optString("sub", ""),
                bvid = o.optString("bvid", ""),
                cid = o.optLong("cid", 0),
                kind = o.optString("kind", "video"),
                status = o.optString("status", "wait"),
                statusText = o.optString("statusText", ""),
                quality = o.optString("quality", ""),
                error = o.optString("error", ""),
                note = o.optString("note", ""),
                path = o.optString("path", ""),
                uri = o.optString("uri", ""),
                done = o.optLong("done", 0),
                total = o.optLong("total", 0),
                speed = o.optLong("speed", 0),
                progress = o.optDouble("progress", 0.0),
                audioOnly = o.optBoolean("audioOnly", false),
                videoOnly = o.optBoolean("videoOnly", false),
                mergePct = o.optInt("mergePct", -1),
                stage = o.optString("stage", ""),
            )
        )
    }
    return out
}

fun parseMineItems(arr: JSONArray?): List<MineItem> {
    if (arr == null) return emptyList()
    val out = ArrayList<MineItem>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val bvid = o.optString("bvid", "")
        val ep = o.optLong("ep", 0)
        if (bvid.isEmpty() && ep == 0L) continue
        out.add(
            MineItem(
                kind = o.optString("kind", "video"),
                bvid = bvid,
                cid = o.optLong("cid", 0),
                ep = ep,
                aid = o.optLong("aid", 0),
                title = o.optString("title", "未命名视频").ifEmpty { "未命名视频" },
                cover = o.optString("cover", ""),
                dur = o.optLong("dur", 0),
                owner = o.optString("owner", ""),
                play = o.optLong("play", 0),
                page = o.optInt("page", 1),
                progress = o.optLong("progress", 0),
                dead = o.optBoolean("dead", false),
            )
        )
    }
    return out
}

fun parseFolders(o: JSONObject): List<MineFolder> {
    val out = mutableListOf<MineFolder>()
    val arr = o.optJSONArray("items") ?: return out
    for (i in 0 until arr.length()) {
        val f = arr.optJSONObject(i) ?: continue
        out.add(MineFolder(f.optLong("id", 0), f.optString("title", "未命名收藏夹"), f.optInt("count", 0)))
    }
    return out
}

fun fmtVer(v: String?): String {
    val s = v ?: ""
    val m = Regex("^dev\\.(\\d+\\.\\d+)$").find(s)
    return if (m != null) "开发版 ${m.groupValues[1]}" else "v$s"
}

fun verLabel(v: String?): String {
    val s = v ?: ""
    return if (s.startsWith("dev.")) fmtVer(s) else if (s.isNotEmpty()) "v" + s.trimStart('v', 'V') else ""
}

fun fmtSz(b: Long): String {
    if (b <= 0) return ""
    val gb = b / 1073741824.0
    if (gb >= 1) return (if (gb >= 10) "%.0f".format(gb) else "%.1f".format(gb)) + " GB"
    val mb = b / 1048576.0
    if (mb >= 100) return Math.round(mb).toString() + " MB"
    if (mb >= 1) return "%.1f".format(mb) + " MB"
    return Math.max(1, Math.round(b / 1024.0)).toString() + " KB"
}

fun size(b: Long): String = if (b <= 0) "0 B" else fmtSz(b)

fun dur(sec: Long): String {
    var s = Math.round(sec.toDouble())
    if (s < 60) return "${s}秒"
    val m = s / 60
    s %= 60
    if (m < 60) return "${m}分" + (if (s < 10) "0" else "") + s + "秒"
    val h = m / 60
    val mm = m % 60
    return "${h}小时" + (if (mm < 10) "0" else "") + mm + "分"
}

fun hms(sec: Long): String {
    val s = Math.max(0, Math.round(sec.toDouble()))
    val h = s / 3600
    val m = (s % 3600) / 60
    val ss = s % 60
    fun p(n: Long) = if (n < 10) "0$n" else "$n"
    return if (h > 0) "$h:${p(m)}:${p(ss)}" else "${m}:${p(ss)}"
}

fun wans(n: Long): String {
    if (n >= 100000000) return ("%.1f".format(n / 100000000.0)).removeSuffix(".0") + "亿"
    if (n >= 10000) return ("%.1f".format(n / 10000.0)).removeSuffix(".0") + "万"
    return n.toString()
}

fun qnName(q: Int): String = when (q) {
    0 -> "自动"; 127 -> "8K"; 126 -> "杜比"; 125 -> "HDR"; 120 -> "4K"; 116 -> "1080P60"
    112 -> "1080P+"; 80 -> "1080P"; 74 -> "720P60"; 64 -> "720P"; 32 -> "480P"; 16 -> "360P"
    else -> "Q$q"
}

fun fullQnName(q: Int): String = when (q) {
    0 -> "自动（最高可用）"; 127 -> "8K 超高清"; 126 -> "杜比视界"; 125 -> "HDR 真彩"; 120 -> "4K 超清"
    116 -> "1080P60"; 112 -> "1080P+"; 80 -> "1080P 高清"; 74 -> "720P60"; 64 -> "720P 高清"
    32 -> "480P 清晰"; 16 -> "360P 流畅"; else -> "清晰度 $q"
}

fun codecName(c: String?): String = when (c) {
    "av1" -> "AV1"; "avc" -> "H.264"; "hevc" -> "H.265"; else -> "自动"
}

fun modeName(m: String?): String = when (m) {
    "video" -> "仅视频"; "audio" -> "仅音频"; else -> "视频+音频"
}

/** 版本号比较（a > b 返回正，a < b 返回负，相等返回 0）——与 UpdateChecker.compareVer 同规则。 */
fun compareVer(a: String, b: String): Int {
    val pa = a.trimStart('v', 'V').split('.').map { it.toIntOrNull() ?: 0 }
    val pb = b.trimStart('v', 'V').split('.').map { it.toIntOrNull() ?: 0 }
    val n = Math.max(pa.size, pb.size)
    for (i in 0 until n) {
        val x = pa.getOrElse(i) { 0 }
        val y = pb.getOrElse(i) { 0 }
        if (x != y) return x - y
    }
    return 0
}
