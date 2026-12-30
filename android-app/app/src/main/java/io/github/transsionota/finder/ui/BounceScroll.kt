package io.github.transsionota.finder.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.overscroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

@Stable
class BounceScrollState internal constructor() : ScrollableState {
    private var offset by mutableFloatStateOf(0f)
    internal val value: Float get() = offset
    val scrollOffset: Float get() = offset
    internal var maxValue: Float = 0f
        private set

    private val delegate = ScrollableState { delta ->
        val old = offset
        val new = (old + delta).coerceIn(0f, maxValue.coerceAtLeast(0f))
        offset = new
        new - old
    }

    override val isScrollInProgress: Boolean get() = delegate.isScrollInProgress
    override val canScrollForward: Boolean get() = true
    override val canScrollBackward: Boolean get() = true
    override fun dispatchRawDelta(delta: Float): Float = delegate.dispatchRawDelta(delta)

    override suspend fun scroll(priority: MutatePriority, block: suspend ScrollScope.() -> Unit) {
        delegate.scroll(priority, block)
    }

    internal fun updateBounds(limit: Float) {
        val safeLimit = limit.coerceAtLeast(0f)
        maxValue = safeLimit
        if (offset > safeLimit) offset = safeLimit
        if (offset < 0f) offset = 0f
    }
}

@Composable
fun rememberBounceScrollState(): BounceScrollState = remember { BounceScrollState() }

/**
 * Attaches iOS/HyperOS-style rubber-band overscroll directly to any LazyColumn
 * or scrollable container while keeping full lazy recycling and horizontal
 * pager swiping intact. Matches BounceScroll's resistance & spring curve.
 */
@Composable
fun Modifier.rubberBandOverscroll(): Modifier {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val maxOffsetPx = with(density) { 140.dp.toPx() }
    val holder = remember(scope, maxOffsetPx) { RubberBandState(maxOffsetPx, scope) }
    return this
        .clipToBounds()
        .nestedScroll(holder.connection)
        .graphicsLayer { translationY = holder.offsetY }
}

private class RubberBandState(
    private val maxOffsetPx: Float,
    private val scope: CoroutineScope,
) {
    var offsetY by mutableFloatStateOf(0f)
        private set
    private var springJob: Job? = null

    private fun resisted(current: Float, delta: Float): Float {
        val room = (maxOffsetPx - abs(current)).coerceAtLeast(0f)
        if (room <= 0f) return current
        val dir = if (current != 0f) sign(current) else sign(delta)
        val pull = abs(delta)
        return current + dir * (room * (pull * 0.55f / (room + pull * 0.55f)))
    }

    private fun springBack(releaseVelocityY: Float) {
        springJob?.cancel()
        val start = offsetY
        if (start == 0f) return
        val initVel = (releaseVelocityY * 0.30f).coerceIn(-1400f, 1400f)
        springJob = scope.launch {
            try {
                animate(
                    initialValue = start,
                    targetValue = 0f,
                    initialVelocity = initVel,
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
                ) { v, _ -> offsetY = v }
            } finally {
                offsetY = 0f
                springJob = null
            }
        }
    }

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            val dy = available.y
            if (dy == 0f || offsetY == 0f) return Offset.Zero
            springJob?.cancel(); springJob = null
            if (offsetY * dy < 0f) {
                return if (abs(dy) <= abs(offsetY)) {
                    val next = offsetY + dy
                    offsetY = if (abs(next) < 0.05f) 0f else next
                    Offset(0f, dy)
                } else {
                    val consumedY = -offsetY
                    offsetY = 0f
                    Offset(0f, consumedY)
                }
            }
            return Offset.Zero
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            val dy = available.y
            if (dy == 0f || source != NestedScrollSource.UserInput) return Offset.Zero
            springJob?.cancel(); springJob = null
            offsetY = resisted(offsetY, dy)
            return Offset(0f, dy)
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (offsetY != 0f) {
                springBack(available.y)
                return available
            }
            return Velocity.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (offsetY != 0f) springBack(available.y)
            return Velocity.Zero
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.bounceVerticalScroll(
    state: BounceScrollState,
    enabled: Boolean = true,
): Modifier {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val effect = remember(state, density) {
        BounceOverscrollEffect(maxOffsetPx = with(density) { 140.dp.toPx() }, scope = scope)
    }
    val flingBehavior: FlingBehavior = ScrollableDefaults.flingBehavior()

    return this
        .clipToBounds()
        .layout { measurable, constraints ->
            val placeable = measurable.measure(
                constraints.copy(minWidth = 0, maxWidth = constraints.maxWidth, minHeight = 0, maxHeight = Constraints.Infinity),
            )
            val width = placeable.width.coerceIn(constraints.minWidth, constraints.maxWidth)
            val height = placeable.height.coerceIn(constraints.minHeight, constraints.maxHeight)
            state.updateBounds((placeable.height - height).toFloat())
            layout(width, height) {
                placeable.placeRelativeWithLayer(0, -state.value.coerceIn(0f, state.maxValue).roundToInt())
            }
        }
        .overscroll(effect)
        .scrollable(
            state = state,
            orientation = Orientation.Vertical,
            overscrollEffect = effect,
            enabled = enabled,
            reverseDirection = true,
            flingBehavior = flingBehavior,
            interactionSource = null,
            bringIntoViewSpec = null,
        )
}

@OptIn(ExperimentalFoundationApi::class)
private class BounceOverscrollEffect(
    private val maxOffsetPx: Float,
    private val scope: CoroutineScope,
) : OverscrollEffect {
    private var translationY by mutableFloatStateOf(0f)
    private var animationJob: Job? = null

    override val isInProgress: Boolean get() = translationY != 0f || animationJob?.isActive == true
    override val effectModifier: Modifier get() = Modifier.graphicsLayer { translationY = this@BounceOverscrollEffect.translationY }

    override fun applyToScroll(delta: Offset, source: NestedScrollSource, performScroll: (Offset) -> Offset): Offset {
        val dy = delta.y
        if (dy == 0f) return performScroll(delta)
        animationJob?.cancel(); animationJob = null
        val current = translationY
        if (current != 0f) {
            if (current * dy < 0f) {
                if (abs(dy) <= abs(current)) {
                    val next = current + dy
                    translationY = if (abs(next) < 0.01f) 0f else next
                    return delta
                }
                val rem = dy + current
                translationY = 0f
                return applyToScroll(Offset(delta.x, rem), source, performScroll)
            }
            translationY = resisted(current, dy)
            return delta
        }
        val consumed = performScroll(Offset(delta.x, dy))
        val leftover = dy - consumed.y
        if (leftover == 0f) return Offset(consumed.x, dy)
        if (source == NestedScrollSource.UserInput) {
            translationY = resisted(0f, leftover)
            return Offset(delta.x, dy)
        }
        return Offset(consumed.x, consumed.y)
    }

    override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
        if (translationY != 0f || animationJob?.isActive == true) {
            springBack(velocity.y)
            return
        }
        performFling(velocity)
    }

    private fun resisted(current: Float, delta: Float): Float {
        val room = (maxOffsetPx - abs(current)).coerceAtLeast(0f)
        if (room <= 0f) return current
        val dir = if (current != 0f) sign(current) else sign(delta)
        val pull = abs(delta)
        return current + dir * (room * (pull * 0.55f / (room + pull * 0.55f)))
    }

    private fun springBack(releaseVelocity: Float) {
        animationJob?.cancel()
        val start = translationY
        if (start == 0f) return
        animationJob = scope.launch {
            try {
                animate(
                    initialValue = start,
                    targetValue = 0f,
                    initialVelocity = (releaseVelocity * 0.30f).coerceIn(-1400f, 1400f),
                    animationSpec = spring(dampingRatio = 0.74f, stiffness = Spring.StiffnessMediumLow),
                ) { v, _ -> translationY = v }
            } finally {
                translationY = 0f
                animationJob = null
            }
        }
    }
}
