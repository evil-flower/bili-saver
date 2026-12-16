package com.evilflower.bilisave.cmp.ui

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skydoves.cloudy.Sky
import com.skydoves.cloudy.cloudy
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 一个底部导航项。badge <= 0 时不显示角标。 */
data class LiquidTabItem(
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector = icon,
    val badge: Int = 0
)

/**
 * 玻璃底板。
 *
 * Cloudy 的 sky/cloudy 采样的是面板背后的内容，不是面板自身。
 * Android 12 以下或低内存设备由调用方关闭 blurEnabled，退化为半透明材质。
 */
@Composable
fun GlassSurface(
    sky: Sky,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(28.dp),
    blurRadius: Int = 80,
    tint: Color = Color.White.copy(alpha = 0.10f),
    blurEnabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier
            .clip(shape)
            .background(if (blurEnabled) Color.Transparent else Color.White.copy(alpha = 0.88f))
    ) {
        if (blurEnabled) {
            Box(
                Modifier
                    .matchParentSize()
                    .cloudy(sky = sky, radius = blurRadius, tint = tint, shape = shape)
            )
            // 很薄的一层乳白基底，保证白色内容滚到下面时仍能读出胶囊轮廓。
            Box(Modifier.matchParentSize().background(Color.White.copy(alpha = 0.18f)))
        } else {
            Box(Modifier.matchParentSize().background(tint.copy(alpha = 0.18f)))
        }

        // 玻璃体积：顶部反光，中部透光，底部轻微环境反射。
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0.00f to Color.White.copy(alpha = 0.36f),
                        0.20f to Color.White.copy(alpha = 0.13f),
                        0.64f to Color.White.copy(alpha = 0.04f),
                        1.00f to Color.White.copy(alpha = 0.16f)
                    )
                )
        )

        // 1dp 对角渐变描边：左上亮，右下淡出。
        Box(
            Modifier
                .matchParentSize()
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        0.00f to Color.White.copy(alpha = 0.96f),
                        0.34f to Color.White.copy(alpha = 0.42f),
                        0.70f to Color.White.copy(alpha = 0.14f),
                        1.00f to Color.White.copy(alpha = 0.30f)
                    ),
                    shape = shape
                )
        )
        content()
    }
}

/**
 * iOS 26 风格悬浮液态玻璃导航栏。
 *
 * - 点击：选中透镜弹簧滑动，页面立即切换。
 * - 长按：透镜对齐手指所在 Tab 的中心，随后跟手拖动并产生拉伸。
 * - 松手：根据位置与速度吸附最近 Tab，吸附动画结束后再切换页面。
 * - 模糊层没有任何手势监听；手势只存在于底栏自身范围内，不会影响后方列表。
 */
@Composable
fun LiquidTabBar(
    sky: Sky,
    selected: Int,
    items: List<LiquidTabItem>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    require(items.isNotEmpty()) { "LiquidTabBar 至少需要一个导航项" }

    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val selectAction = rememberUpdatedState(onSelect)
    val blurEnabled = remember {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.isLowRamDevice
    }

    val barShape = RoundedCornerShape(36.dp)
    val pillShape = RoundedCornerShape(27.dp)
    val position = remember { Animatable(selected.toFloat()) }
    val stretch = remember { Animatable(0f) }
    var dragging by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    var settleJob by remember { mutableStateOf<Job?>(null) }

    var rippleCenter by remember { mutableStateOf(Offset.Zero) }
    var rippleTick by remember { mutableIntStateOf(0) }
    val ripple = remember { Animatable(1f) }
    LaunchedEffect(rippleTick) {
        if (rippleTick > 0) {
            ripple.snapTo(0f)
            ripple.animateTo(1f, tween(520))
        }
    }

    LaunchedEffect(selected) {
        if (!dragging && abs(position.value - selected.toFloat()) > 0.0001f) {
            position.animateTo(
                selected.toFloat(),
                spring(dampingRatio = 0.72f, stiffness = 520f)
            )
        }
    }

    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 1.035f else 1f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 620f),
        label = "pressScale"
    )
    val dragSquash by animateFloatAsState(
        targetValue = if (dragging) 0.93f else 1f,
        animationSpec = spring(dampingRatio = 0.64f, stiffness = 500f),
        label = "dragSquash"
    )

    Box(modifier.fillMaxWidth().height(72.dp)) {
        // 20dp 渐隐阴影。不要用 Modifier.blur/shadow：部分虚拟 GPU 会画成硬边条。
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .height(20.dp)
                .offset(y = 10.dp)
                .background(
                    Brush.verticalGradient(
                        0.0f to Color(0xFF45484F).copy(alpha = 0.08f),
                        1.0f to Color.Transparent
                    ),
                    RoundedCornerShape(20.dp)
                )
        )

        GlassSurface(
            sky = sky,
            modifier = Modifier.matchParentSize(),
            shape = barShape,
            blurRadius = 80,
            tint = Color.White.copy(alpha = 0.10f),
            blurEnabled = blurEnabled
        ) {
            BoxWithConstraints(Modifier.fillMaxSize().padding(5.dp)) {
                val tabWidth = maxWidth / items.size
                val tabPx = with(density) { tabWidth.toPx() }
                val stretchDp = with(density) { stretch.value.toDp() }

                // 可移动液态透镜：宽度变化在两端同时发生，中心不漂移。
                Box(
                    Modifier
                        .offset {
                            IntOffset(
                                (position.value * tabPx - stretch.value / 2f).roundToInt(),
                                0
                            )
                        }
                        .width(tabWidth + stretchDp)
                        .fillMaxHeight()
                        .padding(2.dp)
                        .graphicsLayer {
                            scaleX = pressScale
                            scaleY = pressScale * dragSquash
                        }
                ) {
                    if (blurEnabled) {
                        Box(
                            Modifier
                                .matchParentSize()
                                .blur(7.dp)
                                .background(Color.White.copy(alpha = 0.26f), pillShape)
                        )
                    }
                    Box(
                        Modifier
                            .matchParentSize()
                            .clip(pillShape)
                            .background(
                                Brush.verticalGradient(
                                    0.00f to Color.White.copy(alpha = if (dragging) 0.72f else 0.62f),
                                    0.38f to Color.White.copy(alpha = 0.30f),
                                    0.72f to Color.White.copy(alpha = 0.22f),
                                    1.00f to Color.White.copy(alpha = 0.48f)
                                )
                            )
                            .border(
                                1.dp,
                                Brush.verticalGradient(
                                    listOf(
                                        Color.White.copy(alpha = 0.98f),
                                        Color.White.copy(alpha = 0.30f),
                                        Color.White.copy(alpha = 0.72f)
                                    )
                                ),
                                pillShape
                            )
                    )
                    // 菲涅尔上缘高光 + 极轻的边缘色散。
                    Box(
                        Modifier
                            .matchParentSize()
                            .border(
                                0.6.dp,
                                Brush.linearGradient(
                                    listOf(
                                        Color(0x608BBFFF),
                                        Color(0x08FFFFFF),
                                        Color(0x50FF9FC5)
                                    )
                                ),
                                pillShape
                            )
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(24.dp)
                            .align(Alignment.TopCenter)
                            .clip(pillShape)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.White.copy(alpha = 0.34f), Color.Transparent)
                                )
                            )
                    )
                }

                // 非安卓水波纹：一圈快速扩散并消失的玻璃反光。
                Canvas(Modifier.matchParentSize()) {
                    if (ripple.value < 1f) {
                        val p = ripple.value
                        drawCircle(
                            color = Color.White.copy(alpha = (1f - p) * 0.48f),
                            radius = 12.dp.toPx() + p * tabPx * 0.62f,
                            center = rippleCenter
                        )
                        drawCircle(
                            color = Pink.copy(alpha = (1f - p) * 0.07f),
                            radius = 8.dp.toPx() + p * tabPx * 0.42f,
                            center = rippleCenter
                        )
                    }
                }

                Row(Modifier.fillMaxSize()) {
                    items.forEachIndexed { index, item ->
                        val active = index == selected
                        val iconScale by animateFloatAsState(
                            targetValue = if (active) 1.08f else 1f,
                            animationSpec = spring(dampingRatio = 0.60f, stiffness = 520f),
                            label = "iconScale"
                        )
                        Column(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Box(Modifier.size(29.dp), contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (active) item.selectedIcon else item.icon,
                                    contentDescription = item.label,
                                    modifier = Modifier.size(23.dp).graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    },
                                    tint = if (active) Pink else Color(0xFF7E8288)
                                )
                                if (item.badge > 0) {
                                    Box(
                                        Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = 10.dp, y = (-4).dp)
                                            .defaultMinSize(minWidth = 17.dp)
                                            .height(17.dp)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(Pink)
                                            .padding(horizontal = 4.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (item.badge > 99) "99+" else item.badge.toString(),
                                            color = Color.White,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            lineHeight = 10.sp
                                        )
                                    }
                                }
                            }
                            Text(
                                text = item.label,
                                fontSize = 10.sp,
                                color = if (active) Pink else Color(0xFF7E8288),
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }

                if (tabPx > 0f) {
                    Box(
                        Modifier.matchParentSize().pointerInput(items.size, tabPx) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                settleJob?.cancel()
                                scope.launch { stretch.snapTo(0f) }
                                pressed = true
                                dragging = false
                                rippleCenter = down.position
                                rippleTick++

                                val downIndex = (down.position.x / tabPx)
                                    .toInt().coerceIn(0, items.lastIndex)
                                val grabOffset = down.position.x - downIndex * tabPx
                                var moved = false
                                var lastX = down.position.x
                                var lastTime = down.uptimeMillis
                                var velocity = 0f

                                val longPress = scope.launch {
                                    delay(170)
                                    dragging = true
                                    moved = true
                                    // 长按锚点是这一格的中心，不是胶囊左边缘。
                                    position.snapTo(downIndex.toFloat())
                                }

                                var finished = false
                                while (!finished) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    if (change == null || !change.pressed) {
                                        finished = true
                                        continue
                                    }
                                    val dx = change.position.x - down.position.x
                                    val dy = change.position.y - down.position.y
                                    if (!dragging && (abs(dx) > 12f || abs(dy) > 12f)) {
                                        moved = true
                                        longPress.cancel()
                                    }
                                    if (dragging) {
                                        val raw = ((change.position.x - grabOffset) / tabPx)
                                            .coerceIn(0f, items.lastIndex.toFloat())
                                        val next = position.value + (raw - position.value) * 0.50f
                                        scope.launch {
                                            position.snapTo(next)
                                            stretch.snapTo(
                                                (abs(raw - next) * tabPx * 1.30f)
                                                    .coerceAtMost(tabPx * 0.42f)
                                            )
                                        }
                                        val now = change.uptimeMillis
                                        val dt = (now - lastTime).coerceAtLeast(1L)
                                        velocity = (change.position.x - lastX) / dt
                                        lastX = change.position.x
                                        lastTime = now
                                        change.consume()
                                    }
                                }
                                longPress.cancel()
                                pressed = false
                                val wasDragging = dragging
                                dragging = false

                                if (wasDragging) {
                                    val projected = position.value + velocity * 120f / tabPx
                                    val target = projected.roundToInt().coerceIn(0, items.lastIndex)
                                    settleJob = scope.launch {
                                        launch {
                                            stretch.animateTo(
                                                0f,
                                                spring(dampingRatio = 0.62f, stiffness = 430f)
                                            )
                                        }
                                        position.animateTo(
                                            target.toFloat(),
                                            spring(dampingRatio = 0.62f, stiffness = 430f)
                                        )
                                        // 弹簧吸附完成后再切页。
                                        selectAction.value(target)
                                    }
                                } else if (!moved) {
                                    selectAction.value(downIndex)
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}
