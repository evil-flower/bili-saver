package com.evilflower.bilisave.ui.glass

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.evilflower.bilisave.ui.theme.LocalBiliPalette
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 玻璃渲染上下文（Backdrop 内核）。页面内容挂 [glassSource] 被采样，悬浮层用 [GlassSurface] / [GlassDock]。
 * 结构取自 BiliNext 的 Glass.kt，只保留 Backdrop 2.0.2（vibrancy + blur + lens）。
 */
@Stable
class GlassBackdropState internal constructor(val layerBackdrop: LayerBackdrop)

@Composable
fun rememberGlassBackdropState(): GlassBackdropState {
    val backdrop = rememberLayerBackdrop()
    return remember(backdrop) { GlassBackdropState(backdrop) }
}

/** 挂到需要被玻璃采样的页面内容上。 */
fun Modifier.glassSource(state: GlassBackdropState): Modifier =
    this.layerBackdrop(state.layerBackdrop)

/**
 * 液态玻璃表面：Backdrop 实现（vibrancy + blur + lens + Highlight + Shadow），Android 11 及以下退化为半透明表面。
 */
@Composable
fun GlassSurface(
    state: GlassBackdropState,
    radius: Dp,
    modifier: Modifier = Modifier,
    strength: Float = 0.75f,
    floating: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val palette = LocalBiliPalette.current
    val s = strength.coerceIn(0f, 1f)
    val shape = RoundedCornerShape(radius)
    val surfaceModifier: Modifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val surface = if (palette.isDark) Color(0xFF171821) else Color(0xFFF8F7FD)
        val surfaceAlpha = if (palette.isDark) 0.34f + 0.22f * s else 0.28f + 0.26f * s
        val highlight = if (floating) {
            { Highlight.Default.copy(alpha = (0.55f + 0.35f * s).coerceAtMost(1f)) }
        } else null
        val shadow = if (floating) {
            { Shadow(alpha = 0.20f + 0.12f * s) }
        } else null
        modifier.drawBackdrop(
            backdrop = state.layerBackdrop,
            shape = { shape },
            effects = {
                vibrancy()
                blur((8f + 8f * s).dp.toPx())
                lens(
                    refractionHeight = (18f + 18f * s).dp.toPx(),
                    refractionAmount = (14f + 14f * s).dp.toPx(),
                    depthEffect = true,
                    chromaticAberration = s > 0.3f,
                )
            },
            highlight = highlight,
            shadow = shadow,
            onDrawSurface = { drawRect(surface.copy(alpha = surfaceAlpha)) },
        )
    } else {
        modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    if (palette.isDark) listOf(Color(0xFF1E2029).copy(alpha = 0.92f), Color(0xFF15161D).copy(alpha = 0.90f))
                    else listOf(Color.White.copy(alpha = 0.92f), Color(0xFFF6F5FC).copy(alpha = 0.90f))
                )
            )
            .then(if (floating) Modifier.border(1.dp, Color.White.copy(alpha = 0.85f), shape) else Modifier)
    }
    Box(surfaceModifier) { content() }
}

data class DockTab(val id: String, val label: String, val icon: ImageVector, val badge: Int = 0)

/**
 * 悬浮液态玻璃底栏：BackdropLiquidDock 原样取自 BiliNext（结构照搬 SukiSU-Nova FloatingBottomBar）——
 * 可见胶囊 + 按压高亮 + 隐藏的强调色副本 + 选中块真折射透镜 + 按下即蓄力 / 拖动 / 松手切页手势层。
 * 唯一改动：可见底栏的选中着色跟随透镜的目标位置（anim.targetValue），
 * 按住/拖到别的格时旧选中项立刻熄灭，不会再出现「滑块已到设置、解析还亮着」。
 */
@Composable
fun GlassDock(
    state: GlassBackdropState,
    tabs: List<DockTab>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tabs.isEmpty()) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        BackdropLiquidDock(state, tabs, selectedId, onSelect, modifier)
    } else {
        SimpleDock(state, tabs, selectedId, onSelect, modifier)
    }
}

@Composable
private fun BackdropLiquidDock(
    state: GlassBackdropState,
    tabs: List<DockTab>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier,
) {
    val palette = LocalBiliPalette.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val count = tabs.size
    val selectedIndex = tabs.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    val s = 0.75f
    val dark = palette.isDark
    val pillShape = remember { CircleShape }
    val tabsBackdrop = rememberLayerBackdrop()
    val combined = rememberCombinedBackdrop(state.layerBackdrop, tabsBackdrop)
    val anim = remember(count, scope) {
        LiquidDockAnimation(
            scope = scope,
            initialValue = selectedIndex.toFloat(),
            valueRange = 0f..(count - 1).toFloat(),
            pressedScale = 78f / 56f,
        )
    }
    val onSelectLatest = rememberUpdatedState(onSelect)
    val selectedLatest = rememberUpdatedState(selectedId)
    val tabScaleProvider: () -> Float = remember(anim) { { lerp(1f, 1.2f, anim.pressProgress) } }
    val oneScaleProvider: () -> Float = remember { { 1f } }
    // 可见图标的强调色跟着滑块走（按下/拖到哪一格就亮哪一格，松开前的旧选中格立刻恢复普通色），
    // 不再以 selectedId 为准，否则按住滑块拖到别处时会出现「旧选中 + 滑块内」两个红图标同时亮着。
    val visualIndex by remember(anim, count) {
        derivedStateOf { anim.targetValue.roundToInt().coerceIn(0, count - 1) }
    }

    LaunchedEffect(selectedIndex, count) {
        val target = selectedIndex.toFloat()
        if (abs(anim.targetValue - target) > 0.001f) {
            anim.animateToValue(target)
        }
    }

    val containerColor = (if (dark) Color(0xFF181921) else Color(0xFFF9F8FE))
        .copy(alpha = (0.34f + 0.14f * s).coerceAtMost(0.55f))
    val blurPx = with(density) { (4f + 2f * s).dp.toPx() }
    val lensPx = with(density) { (22f + 4f * s).dp.toPx() }

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
            .height(64.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        val innerPad = with(density) { 4.dp.toPx() }
        val tabWidthPx = ((widthPx - innerPad * 2) / count).coerceAtLeast(0f)

        // 1) 可见的玻璃胶囊（底下页面被模糊、加环境光，边缘带透镜）
        Box(
            Modifier
                .fillMaxSize()
                .drawBackdrop(
                    backdrop = state.layerBackdrop,
                    shape = { pillShape },
                    effects = {
                        vibrancy()
                        blur(blurPx)
                        lens(
                            refractionHeight = lensPx,
                            refractionAmount = lensPx,
                            depthEffect = false,
                            chromaticAberration = false,
                        )
                    },
                    highlight = { Highlight.Default.copy(alpha = 0.55f + 0.25f * s) },
                    shadow = { Shadow(radius = 10.dp, alpha = if (dark) 0.22f else 0.10f) },
                    layerBlock = {
                        val w = size.width.coerceAtLeast(1f)
                        val sc = lerp(1f, 1f + 16.dp.toPx() / w, anim.pressProgress)
                        scaleX = sc
                        scaleY = sc
                    },
                    onDrawSurface = { drawRect(containerColor) },
                )
        ) {
            // 按压高亮 / 波纹（对应 SukiSU InteractiveHighlight）：整块底栏泛白 + 以选中块中心为圆心的柔和光斑
            Box(
                Modifier
                    .matchParentSize()
                    .clip(pillShape)
                    .drawBehind {
                        val ripple = anim.rippleProgress
                        if (ripple > 0.001f) {
                            drawRect(
                                color = Color.White.copy(alpha = 0.06f * ripple),
                                blendMode = BlendMode.Plus,
                            )
                            val center = Offset(
                                x = innerPad + (anim.value + 0.5f) * tabWidthPx,
                                y = size.height / 2f,
                            )
                            val radius = (size.minDimension * 1.2f).coerceAtLeast(1f)
                            val spot = Color.White.copy(alpha = 0.12f * ripple)
                            drawRect(
                                brush = Brush.radialGradient(
                                    0f to spot,
                                    0.5f to spot,
                                    1f to Color.Transparent,
                                    center = center,
                                    radius = radius,
                                ),
                                blendMode = BlendMode.Plus,
                            )
                        }
                    },
            )
            Row(
                Modifier.fillMaxSize().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 与 BiliNext 一致：三格图标文字全部照画，不做任何隐藏。
                // 选中块（透镜）采样的是「带不透明背景的页面层 + 强调色副本」，本身不透明，
                // 会把正下方的可见图标整块盖住，因此不需要再隐藏被盖住的格子。
                // 强调色跟随滑块当前指向的格子（visualIndex），旧选中格离手即恢复普通色。
                tabs.forEachIndexed { index, tab ->
                    val selected = index == visualIndex
                    val tint by animateColorAsState(
                        targetValue = when {
                            selected -> palette.accent
                            dark -> Color(0xFFE4E5EE).copy(alpha = 0.92f)
                            else -> Color(0xFF2B2B35)
                        },
                        animationSpec = spring(dampingRatio = 1f, stiffness = 700f),
                        label = "dockTint",
                    )
                    DockIconLabel(tab, tint, oneScaleProvider, emphasized = selected, modifier = Modifier.weight(1f))
                }
            }
        }

        // 2) 隐藏副本：把同一胶囊 + 主题色图标文字渲染进 tabsBackdrop，供水滴透镜采样
        Row(
            Modifier
                .clearAndSetSemantics {}
                .alpha(0f)
                .layerBackdrop(tabsBackdrop)
                .drawBackdrop(
                    backdrop = state.layerBackdrop,
                    shape = { pillShape },
                    effects = {
                        vibrancy()
                        blur(blurPx)
                        lens(
                            refractionHeight = lensPx,
                            refractionAmount = lensPx,
                            depthEffect = false,
                            chromaticAberration = false,
                        )
                    },
                    highlight = { Highlight.Default.copy(alpha = 0.55f + 0.25f * s) },
                    shadow = { Shadow(radius = 10.dp, alpha = if (dark) 0.22f else 0.10f) },
                    layerBlock = {
                        val w = size.width.coerceAtLeast(1f)
                        val sc = lerp(1f, 1f + 16.dp.toPx() / w, anim.pressProgress)
                        scaleX = sc
                        scaleY = sc
                    },
                    onDrawSurface = { drawRect(containerColor) },
                )
                .height(56.dp)
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach { tab ->
                DockIconLabel(tab, palette.accent, tabScaleProvider, emphasized = true, modifier = Modifier.weight(1f))
            }
        }

        // 3) 选中块：透镜 + 水滴形变（数值全部在 layout/draw 阶段读取，动画期间零重组）
        if (tabWidthPx > 0f) {
            val tabWidthDp = with(density) { tabWidthPx.toDp() }
            Box(
                Modifier
                    .padding(horizontal = 4.dp)
                    .graphicsLayer {
                        translationX = anim.value * tabWidthPx
                    }
                    .drawBackdrop(
                        backdrop = combined,
                        shape = { pillShape },
                        effects = {
                            val p = anim.pressProgress
                            lens(
                                refractionHeight = 10.dp.toPx() * p,
                                refractionAmount = 14.dp.toPx() * p,
                                depthEffect = true,
                                chromaticAberration = p > 0.04f,
                            )
                        },
                        highlight = { Highlight.Default.copy(alpha = anim.pressProgress) },
                        shadow = { Shadow(alpha = 0.10f * anim.pressProgress) },
                        innerShadow = {
                            InnerShadow(
                                radius = 8.dp * anim.pressProgress,
                                color = Color.Black.copy(alpha = 0.15f),
                                alpha = anim.pressProgress,
                            )
                        },
                        layerBlock = {
                            scaleX = anim.scaleX
                            scaleY = anim.scaleY
                            val v = anim.velocity / 10f
                            scaleX /= 1f - (v * 0.75f).coerceIn(-0.2f, 0.2f)
                            scaleY *= 1f - (v * 0.25f).coerceIn(-0.2f, 0.2f)
                        },
                        onDrawSurface = {
                            val p = anim.pressProgress
                            drawRect(
                                color = if (!dark) Color.Black.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.10f),
                                alpha = 1f - p,
                            )
                            drawRect(Color.Black.copy(alpha = 0.03f * p))
                        },
                    )
                    .height(56.dp)
                    .width(tabWidthDp)
            )
        }

        // 4) 手势层：按下即蓄力并把选中块吸附到手指所在格；左右拖动按位移换算目标格；松手按最近格落位。
        Box(
            Modifier
                .matchParentSize()
                .pointerInput(count, tabWidthPx) {
                    val tabPx = tabWidthPx
                    fun indexAt(x: Float): Int =
                        if (tabPx <= 0f) 0 else ((x - innerPad) / tabPx).toInt().coerceIn(0, count - 1)
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (tabPx <= 0f) return@awaitEachGesture
                        val downIndex = indexAt(down.position.x)
                        anim.press()
                        anim.updateValue(downIndex.toFloat())
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val dx = change.position.x - change.previousPosition.x
                            if (dx != 0f) {
                                change.consume()
                                anim.updateValue(anim.targetValue + dx / tabPx)
                            }
                        }
                        val targetIndex = anim.targetValue.roundToInt().coerceIn(0, count - 1)
                        anim.updateValue(targetIndex.toFloat())
                        anim.release()
                        val tab = tabs.getOrNull(targetIndex)
                        if (tab != null && tab.id != selectedLatest.value) {
                            onSelectLatest.value(tab.id)
                        }
                    }
                }
        )
    }
}

@Composable
private fun DockIconLabel(
    tab: DockTab,
    tint: Color,
    scaleProvider: () -> Float,
    emphasized: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalBiliPalette.current
    Box(modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.graphicsLayer {
                val sc = scaleProvider()
                scaleX = sc
                scaleY = sc
            },
        ) {
            Icon(
                imageVector = tab.icon,
                contentDescription = if (emphasized) null else tab.label,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = tab.label,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
                color = tint,
            )
        }
        if (tab.badge > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(start = 26.dp, top = 8.dp)
                    .defaultMinSize(minWidth = 15.dp, minHeight = 15.dp)
                    .clip(CircleShape)
                    .background(palette.accent)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (tab.badge > 99) "99+" else tab.badge.toString(),
                    color = Color.White,
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/** Android 11 及以下的降级底栏：玻璃胶囊 + 浅灰选中块，无折射采样。 */
@Composable
private fun SimpleDock(
    state: GlassBackdropState,
    tabs: List<DockTab>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier,
) {
    val palette = LocalBiliPalette.current
    val count = tabs.size
    val selectedIndex = tabs.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    val position = remember { Animatable(selectedIndex.toFloat()) }
    val scope = rememberCoroutineScope()
    val onSelectLatest = rememberUpdatedState(onSelect)
    val selectedLatest = rememberUpdatedState(selectedId)
    LaunchedEffect(selectedIndex, count) {
        position.animateTo(selectedIndex.toFloat(), spring(dampingRatio = 1f, stiffness = 1000f))
    }
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
            .height(64.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val tabWidth = maxWidth / count
        GlassSurface(state, 32.dp, Modifier.fillMaxSize(), floating = true) {}
        Box(
            Modifier
                .padding(start = 4.dp + tabWidth * position.value, top = 4.dp)
                .width(tabWidth)
                .height(56.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.08f)),
        )
        Row(
            Modifier.matchParentSize().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { i, tab ->
                DockIconLabel(
                    tab,
                    if (i == selectedIndex) palette.accent else Color(0xFF2B2B35),
                    { 1f },
                    emphasized = i == selectedIndex,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Box(
            Modifier
                .matchParentSize()
                .pointerInput(count, tabWidth) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val idx = (down.position.x / tabWidth.toPx()).toInt().coerceIn(0, count - 1)
                        val tab = tabs.getOrNull(idx)
                        if (tab != null && tab.id != selectedLatest.value) onSelectLatest.value(tab.id)
                        scope.launch { }
                    }
                }
        )
    }
}

/** 悬浮操作条 / 顶栏等小型玻璃表面的便捷包装（圆角 + 强度 0.75）。 */
@Composable
fun GlassBar(
    state: GlassBackdropState,
    modifier: Modifier = Modifier,
    radius: Dp = 26.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    GlassSurface(state, radius, modifier, strength = 0.75f, floating = true, content = content)
}
