package com.evilflower.bilisave.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.evilflower.bilisave.AppState
import com.evilflower.bilisave.ConfirmData
import com.evilflower.bilisave.data.UpdateInfo
import com.evilflower.bilisave.data.size
import com.evilflower.bilisave.data.verLabel
import com.evilflower.bilisave.ui.theme.LocalBiliPalette
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

@Composable
fun ToastHost(state: AppState) {
    val msg = state.toastMsg
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible = msg.isNotEmpty(),
            enter = fadeIn() + slideInVertically { it / 3 },
            exit = fadeOut(),
            modifier = Modifier.padding(bottom = 108.dp, start = 24.dp, end = 24.dp),
        ) {
            Text(
                msg, color = Color.White, fontSize = 13.sp, lineHeight = 19.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xD6000000))
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
fun ConfirmDialog(state: AppState, data: ConfirmData) {
    val p = LocalBiliPalette.current
    CenterDialog(onDismiss = { state.confirm = null }) {
        Text(data.title, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
        Text(data.desc, fontSize = 13.sp, lineHeight = 20.sp, color = p.textSecondary, modifier = Modifier.padding(top = 8.dp))
        Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            SoftButton("取消", onClick = { state.confirm = null }, small = false)
            if (data.danger) {
                Box(
                    Modifier
                        .height(42.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(p.danger)
                        .tap {
                            val cb = data.onOk
                            state.confirm = null
                            cb()
                        }
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(data.okText, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            } else {
                PrimaryButton(data.okText, onClick = {
                    val cb = data.onOk
                    state.confirm = null
                    cb()
                }, modifier = Modifier.height(42.dp))
            }
        }
    }
}

@Composable
fun ClipboardDialog(state: AppState, link: String) {
    val p = LocalBiliPalette.current
    CenterDialog(onDismiss = { state.dismissClip() }) {
        Text("检测到剪贴板里的 B 站链接", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
        Text("要把这条链接粘贴到解析输入框并解析吗？", fontSize = 13.sp, color = p.textSecondary, modifier = Modifier.padding(top = 6.dp))
        Text(
            link, fontSize = 12.5.sp, lineHeight = 18.sp, color = p.textPrimary, maxLines = 4,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(p.surfaceSunken)
                .padding(10.dp),
        )
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            SoftButton("忽略", onClick = { state.dismissClip() }, small = false, modifier = Modifier.weight(1f))
            PrimaryButton("粘贴并解析", onClick = { state.acceptClip() }, modifier = Modifier.weight(1.4f), height = 44.dp)
        }
    }
}

@Composable
fun UpdateDialog(state: AppState, info: UpdateInfo) {
    val p = LocalBiliPalette.current
    val dl = state.updDownloading
    val pct: Float = when {
        state.updDownloadedName.isNotEmpty() -> 1f
        state.updProgressTotal > 0 -> (state.updProgressDone.toFloat() / state.updProgressTotal).coerceIn(0f, 1f)
        else -> 0f
    }
    val btnText = when {
        dl && state.updProgressTotal > 0 -> "下载中 " + (pct * 100).toInt() + "%"
        dl -> "准备下载…"
        state.updDownloadedName.isNotEmpty() -> "安装更新"
        state.updFailed -> "重试下载"
        else -> "立即下载"
    }
    CenterDialog(onDismiss = { if (!dl) state.dismissUpdateDialog() }) {
        Text("发现新版本 " + verLabel(info.latest), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
        val sub = "当前版本 " + verLabel(info.current) + (if (info.publishedAt.isNotEmpty()) " · 发布于 " + info.publishedAt.take(10) else "")
        Text(sub, fontSize = 12.sp, color = p.textTertiary, modifier = Modifier.padding(top = 5.dp))
        if (info.notes.isNotEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .heightIn(max = 200.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(p.surfaceSunken)
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                Text(info.notes, fontSize = 12.5.sp, lineHeight = 20.sp, color = p.textSecondary)
            }
        }
        if (dl || state.updProgText.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            ProgressBar(pct)
            Text(state.updProgText, fontSize = 11.5.sp, lineHeight = 17.sp,
                color = if (state.updFailed) p.danger else p.textSecondary, modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(16.dp))
        PrimaryButton(
            btnText,
            onClick = { state.updDownloadClick() },
            enabled = !dl,
            loading = dl,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            GhostButton("忽略此版本", onClick = { state.updSkip() }, color = p.textSecondary,
                modifier = Modifier.then(if (dl) Modifier.alpha(0.4f) else Modifier))
            Spacer(Modifier.weight(1f))
            GhostButton("稍后", onClick = { state.dismissUpdateDialog() }, color = p.textSecondary,
                modifier = Modifier.then(if (dl) Modifier.alpha(0.4f) else Modifier))
        }
    }
}

@Composable
fun QrLoginDialog(state: AppState) {
    val p = LocalBiliPalette.current
    val url = state.qrUrl
    val bmp = remember(url) {
        if (url.isEmpty()) null else try { makeQrBitmap(url, 640) } catch (e: Exception) { null }
    }
    CenterDialog(onDismiss = { state.closeQrLogin() }) {
        Text(
            "扫码登录", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Box(Modifier.fillMaxWidth().padding(top = 14.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(208.dp).clip(RoundedCornerShape(16.dp)).background(p.surfaceSunken),
                contentAlignment = Alignment.Center,
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(), contentDescription = "登录二维码",
                        modifier = Modifier.size(200.dp),
                    )
                } else {
                    Text(
                        if (state.qrFailed) "获取失败" else "正在获取二维码…",
                        fontSize = 12.5.sp, color = p.textTertiary,
                    )
                }
            }
        }
        Text(
            state.qrStatus,
            fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold,
            color = when {
                state.qrOk -> p.success
                state.qrFailed -> p.danger
                else -> p.textPrimary
            },
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            textAlign = TextAlign.Center,
        )
        Text(
            "用 B 站 App 扫一扫，扫完在手机上点「确认登录」",
            fontSize = 11.5.sp, lineHeight = 17.sp, color = p.textTertiary,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            textAlign = TextAlign.Center,
        )
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SoftButton("刷新二维码", onClick = { state.startQrLogin() }, modifier = Modifier.weight(1f), small = false)
            SoftButton("关闭", onClick = { state.closeQrLogin() }, modifier = Modifier.weight(1f), small = false)
        }
    }
}

private fun makeQrBitmap(text: String, size: Int): Bitmap {
    val hints = mapOf(
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.MARGIN to 1,
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
    )
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val w = m.width
    val h = m.height
    val px = IntArray(w * h)
    for (y in 0 until h) {
        val off = y * w
        for (x in 0 until w) px[off + x] = if (m[x, y]) 0xFF18191C.toInt() else 0xFFFFFFFF.toInt()
    }
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
}
