package com.evilflower.bilisave.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.MutatorMutex
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.time.TimeSource

/**
 * 底栏选中块（透镜）的拖拽 / 按压动画模型 —— 原封不动取自 BiliNext 的 LiquidDockAnimation.kt。
 *
 * 行为对照 SukiSU-Nova 的 FloatingBottomBar（其源头为 compose-miuix-ui 的 IosLiquidGlassNavigationBar，
 * Apache-2.0）使用的 DampedDragAnimation：
 * - value：选中块位置（以「第几格」为单位，可带小数），越界弹簧；
 * - pressProgress：0→1 表示被按住/正在切换，驱动透镜折射、放大倍数与高光；松手后等位移基本落位再回落；
 * - scaleX / scaleY：按下时放大到 pressedScale（带欠阻尼回弹），松手回落到 1；
 * - velocity：拖动 / 位移的速度（归一化到整条底栏），供水滴拉伸与压扁使用；
 * - rippleProgress：按下时 0→1 的按压高亮（对应 SukiSU 的 InteractiveHighlight，整块底栏泛白 + 选中块处扩散光斑）；
 * - release 的回弹使用 spring(0.6/0.7, 250)，所以落位时有可见的 Q 弹晃动。
 */
internal class LiquidDockAnimation(
    private val scope: CoroutineScope,
    initialValue: Float,
    private val valueRange: ClosedRange<Float>,
    pressedScale: Float,
    private val visibilityThreshold: Float = 0.001f,
) {
    private val pressedScale = pressedScale

    private val valueSpec: SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 1000f, visibilityThreshold = visibilityThreshold)
    private val velocitySpec: SpringSpec<Float> = spring(dampingRatio = 0.5f, stiffness = 300f, visibilityThreshold = visibilityThreshold * 10f)
    private val pressSpec: SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 1000f, visibilityThreshold = 0.001f)
    private val scaleXSpec: SpringSpec<Float> = spring(dampingRatio = 0.6f, stiffness = 250f, visibilityThreshold = 0.001f)
    private val scaleYSpec: SpringSpec<Float> = spring(dampingRatio = 0.7f, stiffness = 250f, visibilityThreshold = 0.001f)

    private val valueAnimation = Animatable(initialValue, visibilityThreshold)
    private val velocityAnimation = Animatable(0f, 5f)
    private val pressAnimation = Animatable(0f, 0.001f)
    private val scaleXAnimation = Animatable(1f, 0.001f)
    private val scaleYAnimation = Animatable(1f, 0.001f)
    // 按压高亮：spring(0.5, 300)。按下后白色泛光 + 选中块位置的光斑一起浮现，松手立即回落到 0。
    private val rippleAnimation = Animatable(0f, 0.001f)
    private val rippleSpec: SpringSpec<Float> = spring(dampingRatio = 0.5f, stiffness = 300f, visibilityThreshold = 0.001f)

    private val mutex = MutatorMutex()
    private var pressJob: Job? = null
    private var releaseJob: Job? = null
    private var rippleJob: Job? = null

    private val velocityTracker = VelocityTracker()
    private val startMark = TimeSource.Monotonic.markNow()

    val value: Float get() = valueAnimation.value
    val targetValue: Float get() = valueAnimation.targetValue
    val pressProgress: Float get() = pressAnimation.value
    val scaleX: Float get() = scaleXAnimation.value
    val scaleY: Float get() = scaleYAnimation.value
    val velocity: Float get() = velocityAnimation.value
    val rippleProgress: Float get() = rippleAnimation.value
    private val span: Float get() = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-6f)

    fun press() {
        releaseJob?.cancel()
        pressJob?.cancel()
        velocityTracker.resetTracking()
        pressJob = scope.launch {
            launch { pressAnimation.animateTo(1f, pressSpec) }
            launch { scaleXAnimation.animateTo(pressedScale, scaleXSpec) }
            launch { scaleYAnimation.animateTo(pressedScale, scaleYSpec) }
        }
        rippleJob?.cancel()
        rippleJob = scope.launch { rippleAnimation.animateTo(1f, rippleSpec) }
    }

    fun release() {
        releaseJob?.cancel()
        // 高亮在松手瞬间就退，不等位移落位。
        rippleJob?.cancel()
        rippleJob = scope.launch { rippleAnimation.animateTo(0f, rippleSpec) }
        releaseJob = scope.launch {
            awaitFrame()
            if (value != targetValue) {
                val threshold = span * 0.025f
                snapshotFlow { valueAnimation.value }.first { abs(it - valueAnimation.targetValue) < threshold }
            }
            launch { pressAnimation.animateTo(0f, pressSpec) }
            launch { scaleXAnimation.animateTo(1f, scaleXSpec) }
            launch { scaleYAnimation.animateTo(1f, scaleYSpec) }
        }
    }

    /** 拖拽时调用：把手指位移换算成新的目标格数（弹簧快速跟随）。 */
    fun updateValue(value: Float) {
        val target = value.coerceIn(valueRange)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            valueAnimation.animateTo(target, valueSpec) { trackVelocity() }
        }
    }

    /** 点击 / 外部切换选中项：按下蓄力 → 移动到目标 → 回弹释放。 */
    fun animateToValue(value: Float) {
        scope.launch {
            mutex.mutate {
                press()
                val target = value.coerceIn(valueRange)
                launch { valueAnimation.animateTo(target, valueSpec) { trackVelocity() } }
                if (velocity != 0f) launch { velocityAnimation.animateTo(0f, velocitySpec) }
                release()
            }
        }
    }

    /** 强制取消（例如动画关闭）时直接落位。 */
    fun snapTo(value: Float) {
        scope.launch {
            pressJob?.cancel()
            releaseJob?.cancel()
            valueAnimation.snapTo(value.coerceIn(valueRange))
            pressAnimation.snapTo(0f)
            scaleXAnimation.snapTo(1f)
            scaleYAnimation.snapTo(1f)
            velocityAnimation.snapTo(0f)
            rippleJob?.cancel()
            rippleAnimation.snapTo(0f)
        }
    }

    private fun trackVelocity() {
        velocityTracker.addPosition(
            startMark.elapsedNow().inWholeMilliseconds,
            Offset(value, 0f),
        )
        val target = velocityTracker.calculateVelocity().x / span
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            velocityAnimation.snapTo(target)
        }
    }
}
