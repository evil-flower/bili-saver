package com.evilflower.bilisave.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.evilflower.bilisave.AppState
import com.evilflower.bilisave.ConfirmData
import com.evilflower.bilisave.data.UpdateInfo
import com.evilflower.bilisave.data.size
import com.evilflower.bilisave.data.verLabel
import com.evilflower.bilisave.ui.theme.LocalBiliPalette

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
