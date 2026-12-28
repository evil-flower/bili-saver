package com.evilflower.bilisave.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.evilflower.bilisave.PickerData
import com.evilflower.bilisave.ui.theme.BiliIcons
import com.evilflower.bilisave.ui.theme.LocalBiliPalette

@Composable
fun Modifier.tap(onClick: () -> Unit): Modifier = tap(true, onClick)

@Composable
fun Modifier.tap(enabled: Boolean, onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    return this.clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
}

/** 按压回弹：按下时缩到 pressedScale，松手弹簧回弹（对应旧版按钮 / 步进器 / 返回的按压缩放）。 */
@Composable
fun pressModifier(
    enabled: Boolean = true,
    pressedScale: Float = 0.96f,
    onClick: () -> Unit,
): Modifier {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val sc by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "pressScale",
    )
    return Modifier
        .graphicsLayer { scaleX = sc; scaleY = sc }
        .clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
}

/** 列表卡片入场：淡入 + 上移 12dp，按 index 最多错开 6 档 × 45ms（对应旧版 fadeUp 阶梯入场）。 */
@Composable
fun FadeUp(index: Int = 0, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val delay = index.coerceIn(0, 6) * 45
    AnimatedVisibility(
        visible = shown,
        enter = fadeIn(tween(320, delayMillis = delay)) +
            slideInVertically(tween(320, delayMillis = delay)) { it / 9 },
        exit = fadeOut(tween(120)),
        modifier = modifier,
    ) { content() }
}

/** 白色大圆角卡片（BiliNext 风格的柔和投影 + 18~22dp 圆角）。 */
@Composable
fun BiliCard(
    modifier: Modifier = Modifier,
    padding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier
            .fillMaxWidth()
            .shadow(
                elevation = 10.dp,
                shape = shape,
                clip = false,
                ambientColor = Color(0x142B2B40),
                spotColor = Color(0x152B2B40),
            )
            .clip(shape)
            .background(LocalBiliPalette.current.surfaceRaised)
            .padding(padding),
        content = content,
    )
}

@Composable
fun CardTitle(text: String, tip: String? = null, modifier: Modifier = Modifier) {
    val p = LocalBiliPalette.current
    Row(
        modifier.fillMaxWidth().padding(bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
        if (!tip.isNullOrEmpty()) {
            Spacer(Modifier.weight(1f))
            Text(tip, fontSize = 11.5.sp, color = p.textTertiary)
        }
    }
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    height: Dp = 46.dp,
) {
    val p = LocalBiliPalette.current
    val shape = RoundedCornerShape(16.dp)
    val brush = if (enabled && !loading) {
        Brush.horizontalGradient(listOf(p.accent, p.accentAlt))
    } else {
        Brush.horizontalGradient(listOf(Color(0xFFD5D7DB), Color(0xFFD5D7DB)))
    }
    Box(
        modifier
            .height(height)
            .clip(shape)
            .background(brush)
            .then(pressModifier(enabled && !loading, onClick = onClick))
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
        } else {
            Text(text, color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
fun SoftButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    small: Boolean = true,
) {
    val p = LocalBiliPalette.current
    val bg = when {
        danger -> Color(0xFFFFF0F2)
        else -> p.surfaceSunken
    }
    val fg = when {
        !enabled -> p.textTertiary
        danger -> p.danger
        else -> p.textPrimary
    }
    val shape = RoundedCornerShape(if (small) 12.dp else 16.dp)
    Box(
        modifier
            .clip(shape)
            .background(bg.copy(alpha = if (enabled) 1f else 0.6f))
            .then(pressModifier(enabled, onClick = onClick))
            .padding(horizontal = if (small) 12.dp else 16.dp, vertical = if (small) 8.dp else 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = fg,
            fontSize = if (small) 12.5.sp else 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
fun GhostButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color? = null) {
    val p = LocalBiliPalette.current
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .then(pressModifier(onClick = onClick))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = color ?: p.accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun BiliSwitch(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val p = LocalBiliPalette.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val x by animateDpAsState(
        if (checked) 19.dp else 2.dp,
        spring(dampingRatio = 0.72f, stiffness = 620f),
        label = "sw",
    )
    val bg by androidx.compose.animation.animateColorAsState(
        targetValue = if (checked) p.accent else Color(0xFFD9DADF).copy(alpha = if (enabled) 1f else 0.55f),
        animationSpec = tween(180),
        label = "swBg",
    )
    val stretch by animateFloatAsState(
        targetValue = if (pressed && enabled) 1.22f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "swStretch",
    )
    Box(
        modifier
            .size(46.dp, 28.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(interactionSource = src, indication = null, enabled = enabled) { onChange(!checked) },
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset(x = x)
                .graphicsLayer {
                    // 按压时滑块横向拉伸、纵向略压扁（对应旧版开关按压拉伸）
                    scaleX = stretch
                    scaleY = if (pressed && enabled) 0.92f else 1f
                }
                .size(24.dp)
                .shadow(2.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

/** 分段选择（下载内容 / 视频编码 / 弹幕处理 / 弹幕显示区域），选中块平滑滑动。 */
@Composable
fun Segmented(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val p = LocalBiliPalette.current
    val shape = RoundedCornerShape(12.dp)
    val n = options.size.coerceAtLeast(1)
    val selIndex = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(p.surfaceSunken)
            .padding(3.dp),
    ) {
        val tabW = maxWidth / n
        val x by animateDpAsState(
            targetValue = tabW * selIndex,
            animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.82f, stiffness = 560f),
            label = "segX",
        )
        Box(
            Modifier
                .offset(x = x)
                .width(tabW)
                .height(32.dp)
                .shadow(
                    elevation = 1.5.dp,
                    shape = RoundedCornerShape(9.dp),
                    clip = false,
                    ambientColor = Color(0x122B2B40),
                    spotColor = Color(0x162B2B40),
                )
                .clip(RoundedCornerShape(9.dp))
                .background(if (enabled) p.surfaceRaised else p.surfaceSunken),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            options.forEach { (value, label) ->
                val on = value == selected
                val fg by androidx.compose.animation.animateColorAsState(
                    targetValue = when {
                        !enabled -> p.textTertiary.copy(alpha = 0.5f)
                        on -> p.accent
                        else -> p.textSecondary
                    },
                    animationSpec = tween(180),
                    label = "segFg",
                )
                Box(
                    Modifier
                        .weight(1f)
                        .height(32.dp)
                        .tap(enabled) { onSelect(value) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        fontSize = 12.5.sp,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                        color = fg,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
fun Stepper(value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    val p = LocalBiliPalette.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        StepBtn("−", enabled = value > min) { onChange((value - 1).coerceAtLeast(min)) }
        Text(
            value.toString(),
            modifier = Modifier.width(34.dp),
            color = p.textPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        StepBtn("+", enabled = value < max) { onChange((value + 1).coerceAtMost(max)) }
    }
}

@Composable
private fun StepBtn(label: String, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalBiliPalette.current
    Box(
        Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(p.surfaceSunken)
            .then(pressModifier(enabled, 0.9f, onClick)),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (enabled) p.textPrimary else p.textTertiary)
    }
}

@Composable
fun BiliTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    maxLength: Int = 0,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val p = LocalBiliPalette.current
    BasicTextField(
        value = value,
        onValueChange = { v -> onValueChange(if (maxLength > 0) v.take(maxLength) else v) },
        modifier = modifier,
        singleLine = singleLine,
        textStyle = TextStyle(fontSize = 14.sp, color = p.textPrimary),
        cursorBrush = SolidColor(p.accent),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(p.surfaceSunken)
                    .padding(horizontal = 13.dp, vertical = 13.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text(placeholder, color = p.textTertiary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                inner()
            }
        },
    )
}

/** 设置 / 列表通用行。 */
@Composable
fun SettingRow(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    titleSize: Float = 14f,
    trailing: @Composable RowScope.() -> Unit,
) {
    val p = LocalBiliPalette.current
    Row(
        modifier.fillMaxWidth().padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, fontSize = titleSize.sp, fontWeight = FontWeight.Medium, color = p.textPrimary)
            if (!subtitle.isNullOrEmpty()) {
                Text(subtitle, fontSize = 11.5.sp, lineHeight = 16.sp, color = p.textTertiary, modifier = Modifier.padding(top = 3.dp))
            }
        }
        trailing()
    }
}

@Composable
fun CheckCircle(on: Boolean, onToggle: (() -> Unit)? = null) {
    val p = LocalBiliPalette.current
    val scale = remember { Animatable(1f) }
    var prev by remember { mutableStateOf(on) }
    LaunchedEffect(on) {
        if (on && !prev) {
            scale.snapTo(0.74f)
            scale.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 520f))
        } else if (!on && prev) {
            scale.snapTo(0.9f)
            scale.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 600f))
        }
        prev = on
    }
    val bg by androidx.compose.animation.animateColorAsState(
        targetValue = if (on) p.accent else Color.Transparent, animationSpec = tween(150), label = "cbBg",
    )
    Box(
        Modifier
            .size(22.dp)
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .clip(CircleShape)
            .background(bg)
            .border(1.6.dp, if (on) p.accent else Color(0xFFC9CBD2), CircleShape)
            .then(if (onToggle != null) Modifier.tap(onToggle) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (on) Icon(BiliIcons.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
    }
}

@Composable
fun StatusTag(text: String, color: Color, bg: Color) {
    Box(
        Modifier.clip(RoundedCornerShape(7.dp)).background(bg).padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Text(text, color = color, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun ProgressBar(fraction: Float, modifier: Modifier = Modifier, color: Color? = null) {
    val p = LocalBiliPalette.current
    val f = fraction.coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .height(5.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(p.surfaceSunken),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(f)
                .clip(RoundedCornerShape(4.dp))
                .then(
                    if (color != null) Modifier.background(color)
                    else Modifier.background(Brush.horizontalGradient(listOf(p.accent, p.accentAlt)))
                ),
        )
    }
}

@Composable
fun DividerLine(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(LocalBiliPalette.current.divider.copy(alpha = 0.7f)))
}

/** 圆形头像：优先本地 data URL 缓存（离线可用），否则 Coil 加载远端地址。 */
@Composable
fun AvatarImage(localDataUrl: String, url: String, size: Dp, modifier: Modifier = Modifier) {
    val p = LocalBiliPalette.current
    val bmp: ImageBitmap? = remember(localDataUrl) {
        if (localDataUrl.startsWith("data:image") && localDataUrl.contains(",")) {
            try {
                val b64 = localDataUrl.substringAfter(",")
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            } catch (e: Exception) { null }
        } else null
    }
    val shape = CircleShape
    Box(
        modifier.size(size).clip(shape).background(p.surfaceSunken),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(bitmap = bmp, contentDescription = null, modifier = Modifier.fillMaxSize().clip(shape), contentScale = ContentScale.Crop)
        } else if (url.isNotEmpty()) {
            AsyncImage(model = url, contentDescription = null, modifier = Modifier.fillMaxSize().clip(shape), contentScale = ContentScale.Crop)
        } else {
            Text("B", color = p.textTertiary, fontSize = (size.value * 0.4f).sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun CoverImage(url: String, modifier: Modifier = Modifier, radius: Dp = 10.dp) {
    val p = LocalBiliPalette.current
    val shape = RoundedCornerShape(radius)
    Box(modifier.clip(shape).background(p.surfaceSunken)) {
        if (url.isNotEmpty()) {
            AsyncImage(model = url, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

/** 通用对话框容器：暗色遮罩 + 居中白色圆角卡片。 */
@Composable
fun CenterDialog(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val v = remember { Animatable(0f) }
    LaunchedEffect(Unit) { v.animateTo(1f, spring(dampingRatio = 0.66f, stiffness = 380f)) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = v.value.coerceIn(0f, 1f) }
                .background(Color(0x66000000))
                .tap { onDismiss() }
                .padding(horizontal = 22.dp),
            contentAlignment = Alignment.Center,
        ) {
            val noop: () -> Unit = {}
            val src = remember { MutableInteractionSource() }
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 380.dp)
                    .graphicsLayer {
                        val t = v.value
                        scaleX = lerp(0.88f, 1f, t)
                        scaleY = lerp(0.88f, 1f, t)
                        translationY = lerp(36f, 0f, t)
                    }
                    .shadow(18.dp, RoundedCornerShape(26.dp))
                    .clip(RoundedCornerShape(26.dp))
                    .background(Color.White)
                    .clickable(interactionSource = src, indication = null, onClick = noop)
                    .padding(20.dp),
                content = content,
            )
        }
    }
}

/** 底部弹层式选择器（清晰度 / 编码 / 下载内容）。 */
@Composable
fun PickerDialog(data: PickerData, onDismiss: () -> Unit) {
    val p = LocalBiliPalette.current
    val scroll = rememberScrollState()
    val v = remember { Animatable(0f) }
    LaunchedEffect(Unit) { v.animateTo(1f, spring(dampingRatio = 0.84f, stiffness = 380f)) }
    val selIdx = data.options.indexOfFirst { it.value == data.selected }
    val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.toPx() }
    androidx.compose.runtime.LaunchedEffect(data, scroll.maxValue) {
        if (scroll.maxValue > 0 && selIdx > 2) {
            scroll.scrollTo((rowPx * (selIdx - 2)).toInt().coerceAtMost(scroll.maxValue))
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = v.value.coerceIn(0f, 1f) }
                .background(Color(0x4D000000))
                .tap { onDismiss() },
            contentAlignment = Alignment.BottomCenter,
        ) {
            val noop: () -> Unit = {}
            val src = remember { MutableInteractionSource() }
            Column(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        translationY = (1f - v.value).coerceAtLeast(0f) * size.height
                    }
                    .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .background(Color.White)
                    .clickable(interactionSource = src, indication = null, onClick = noop)
                    .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 26.dp),
            ) {
                Text(data.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = p.textPrimary)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.heightIn(max = 430.dp).verticalScroll(scroll)) {
                    data.options.forEachIndexed { i, opt ->
                        val sel = opt.value == data.selected
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .tap {
                                    data.onPick(opt.value)
                                    onDismiss()
                                }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(opt.title, fontSize = 14.5.sp, color = if (sel) p.accent else p.textPrimary,
                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium)
                                if (opt.subtitle.isNotEmpty()) {
                                    Text(opt.subtitle, fontSize = 11.5.sp, lineHeight = 16.sp, color = p.textTertiary, modifier = Modifier.padding(top = 3.dp))
                                }
                            }
                            if (sel) {
                                Icon(BiliIcons.Check, contentDescription = null, tint = p.accent, modifier = Modifier.size(18.dp))
                            } else {
                                Spacer(Modifier.size(18.dp))
                            }
                        }
                        if (i < data.options.size - 1) DividerLine()
                    }
                }
                if (data.hint.isNotEmpty()) {
                    Text(data.hint, fontSize = 11.5.sp, lineHeight = 17.sp, color = p.textTertiary, modifier = Modifier.padding(top = 10.dp))
                }
            }
        }
    }
}
