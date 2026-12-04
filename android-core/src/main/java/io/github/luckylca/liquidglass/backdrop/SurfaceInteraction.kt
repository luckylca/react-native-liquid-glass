package io.github.luckylca.liquidglass.backdrop
import io.github.luckylca.liquidglass.backdrop.GlassViewController.Companion.REFERENCE_PROFILE_BUTTON
import io.github.luckylca.liquidglass.backdrop.GlassViewController.Companion.BUTTON_SPRING_STIFFNESS
import io.github.luckylca.liquidglass.backdrop.GlassViewController.Companion.BUTTON_SPRING_DAMPING
import io.github.luckylca.liquidglass.backdrop.GlassViewController.Companion.CONTROL_SPRING_STIFFNESS
import io.github.luckylca.liquidglass.backdrop.GlassViewController.Companion.SPRING_SETTLE_THRESHOLD

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RenderNode
import android.os.Build
import android.view.MotionEvent
import android.view.View
import androidx.annotation.ColorInt
import io.github.luckylca.liquidglass.core.GlassRenderTier
import io.github.luckylca.liquidglass.core.GlassOpticsModel
import io.github.luckylca.liquidglass.core.SdfScaleLensConfig
import io.github.luckylca.liquidglass.backdrop.internal.GlassFrame
import io.github.luckylca.liquidglass.backdrop.internal.GlassViewRenderer
import io.github.luckylca.liquidglass.telemetry.LiquidGlassPerfTelemetry
import io.github.luckylca.liquidglass.telemetry.LiquidGlassTrace
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Package-internal interaction and rendering helpers; state remains owned by the host. */
internal fun GlassViewController.resetNativePress() {
    host.removeCallbacks(pressAnimationFrame)
    host.removeCallbacks(externalPressPointerBaselineFrame)
    externalPressAwaitingPointerBaseline = false
    pressStartedAtNanos = 0L
    pointerDown = false
    externalButtonProgress = 0f
    pressAmount = 0f
    pressVelocity = 0f
    pressTarget = 0f
    pressStartValue = 0f
    pressStartVelocity = 0f
    dragX = 0f
    dragY = 0f
    dragTargetX = 0f
    dragTargetY = 0f
    dragStartValueX = 0f
    dragStartValueY = 0f
    dragStartVelocityX = 0f
    dragStartVelocityY = 0f
    dragVelocityX = 0f
    dragVelocityY = 0f
    pointerVelocityXDpPerSecond = 0f
    pointerVelocityYDpPerSecond = 0f
    applyInteractionTransform()
    host.invalidate()
}

internal fun GlassViewController.beginExternalButtonPress() {
    host.removeCallbacks(externalPressPointerBaselineFrame)
    externalPressAwaitingPointerBaseline = true
    dragX = 0f
    dragY = 0f
    dragTargetX = 0f
    dragTargetY = 0f
    dragVelocityX = 0f
    dragVelocityY = 0f
    pointerVelocityXDpPerSecond = 0f
    pointerVelocityYDpPerSecond = 0f
    pointerDown = true
    // Keep the initial press stationary until the current Reanimated
    // coordinates have both had a chance to reach the native view.
    pressX = 0f
    pressY = 0f
    host.postOnAnimation(externalPressPointerBaselineFrame)
    animatePress(1f)
}

internal fun GlassViewController.captureExternalPressPointerBaseline() {
    externalPressAwaitingPointerBaseline = false
    val density = host.resources.displayMetrics.density
    pressX = interactionPointXDp * density
    pressY = interactionPointYDp * density
    dragStartX = pressX
    dragStartY = pressY
    dragX = 0f
    dragY = 0f
    dragTargetX = 0f
    dragTargetY = 0f
    dragVelocityX = 0f
    dragVelocityY = 0f
    pointerVelocityXDpPerSecond = 0f
    pointerVelocityYDpPerSecond = 0f
    applyInteractionTransform()
    reportConsumerDirty(GlassBackdropDirtyReason.OPTICS)
    host.invalidate()
}

internal fun GlassViewController.endExternalButtonPress() {
    if (!pointerDown) return
    if (externalPressAwaitingPointerBaseline) {
        host.removeCallbacks(externalPressPointerBaselineFrame)
        captureExternalPressPointerBaseline()
    }
    pointerDown = false
    // The pinned reference snaps the pointer position during movement and
    // releases it to a 300/0.5 spring with zero inherited pointer speed.
    animatePress(target = 0f)
}

internal fun GlassViewController.updateExternalButtonPointer() {
    if (!pointerDown || referenceInteractionProfile != 0) return
    if (externalPressAwaitingPointerBaseline) return
    val density = host.resources.displayMetrics.density
    pressX = interactionPointXDp * density
    pressY = interactionPointYDp * density
    dragX = pressX - dragStartX
    dragY = pressY - dragStartY
    dragTargetX = dragX
    dragTargetY = dragY
    applyInteractionTransform()
    reportConsumerDirty(GlassBackdropDirtyReason.OPTICS)
    host.invalidate()
}

internal fun GlassViewController.animatePress(target: Float, releaseDragVelocityX: Float? = null, releaseDragVelocityY: Float? = null) {
    val now = System.nanoTime()
    advancePressAnimation(now)
    host.removeCallbacks(pressAnimationFrame)
    pressTarget = target
    pressStartValue = pressAmount
    pressStartVelocity = pressVelocity
    pressStartedAtNanos = now
    if (referenceInteractionProfile == 0 && !pointerDown) {
        dragTargetX = 0f
        dragTargetY = 0f
    }
    dragStartValueX = dragX
    dragStartValueY = dragY
    dragStartVelocityX = releaseDragVelocityX ?: dragVelocityX
    dragStartVelocityY = releaseDragVelocityY ?: dragVelocityY
    dragVelocityX = dragStartVelocityX
    dragVelocityY = dragStartVelocityY
    val pressSettled = abs(pressStartValue - target) < SPRING_SETTLE_THRESHOLD && abs(pressVelocity) < SPRING_SETTLE_THRESHOLD
    val dragSettled = referenceInteractionProfile != 0 || (
        abs(dragStartValueX - dragTargetX) < SPRING_SETTLE_THRESHOLD &&
            abs(dragStartValueY - dragTargetY) < SPRING_SETTLE_THRESHOLD &&
            abs(dragVelocityX) < SPRING_SETTLE_THRESHOLD &&
            abs(dragVelocityY) < SPRING_SETTLE_THRESHOLD
        )
    if (pressSettled && dragSettled) {
        pressAmount = target
        pressVelocity = 0f
        pressStartedAtNanos = 0L
        if (referenceInteractionProfile == 0 && !pointerDown) {
            dragX = dragTargetX
            dragY = dragTargetY
            dragVelocityX = 0f
            dragVelocityY = 0f
        }
        applyInteractionTransform()
        reportConsumerDirty(GlassBackdropDirtyReason.OPTICS)
        host.invalidate()
        return
    }
    host.postOnAnimation(pressAnimationFrame)
}

internal fun GlassViewController.advancePressAnimation(nowNanos: Long): Boolean {
    if (pressStartedAtNanos == 0L) return false
    val elapsed = ((nowNanos - pressStartedAtNanos).coerceAtLeast(0L) / 1_000_000_000.0).toFloat()
    val (stiffness, damping) = when (referenceInteractionProfile) {
        1, 2, 3 -> Pair(CONTROL_SPRING_STIFFNESS, 1f)
        else -> Pair(BUTTON_SPRING_STIFFNESS, BUTTON_SPRING_DAMPING)
    }
    val omega = sqrt(stiffness)
    val x0 = pressStartValue - pressTarget
    val v0 = pressStartVelocity
    val offset: Float
    val velocity: Float
    if (damping >= 1f) {
        val decay = exp(-omega * elapsed)
        offset = x0 * decay + (v0 + omega * x0) * elapsed * decay
        velocity = -omega * x0 * decay + (v0 + omega * x0) * (decay - omega * elapsed * decay)
    } else {
        val omegaD = omega * sqrt(1f - damping * damping)
        val decay = exp(-damping * omega * elapsed)
        val cosWd = cos(omegaD * elapsed)
        val sinWd = sin(omegaD * elapsed)
        val b0 = (v0 + damping * omega * x0) / omegaD
        offset = x0 * decay * cosWd + b0 * decay * sinWd
        velocity = -damping * omega * offset + decay * (-x0 * omegaD * sinWd + b0 * omegaD * cosWd)
    }
    pressAmount = pressTarget + offset
    pressVelocity = velocity
    var dragXSettled = true
    var dragYSettled = true
    if (referenceInteractionProfile == 0) {
        if (pointerDown) {
            // The reference snaps both axes to the active pointer. Do not
            // let the press spring's clock pull the drag point back toward
            // the stale down position while the finger is moving.
            dragX = dragTargetX
            dragY = dragTargetY
            dragVelocityX = 0f
            dragVelocityY = 0f
        } else {
            val dragXResult = springValue(
                dragStartValueX,
                dragStartVelocityX,
                dragTargetX,
                elapsed,
                BUTTON_SPRING_DAMPING,
            )
            dragX = dragXResult.first
            dragVelocityX = dragXResult.second
            val dragYResult = springValue(
                dragStartValueY,
                dragStartVelocityY,
                dragTargetY,
                elapsed,
                BUTTON_SPRING_DAMPING,
            )
            dragY = dragYResult.first
            dragVelocityY = dragYResult.second
            dragXSettled = abs(dragX - dragTargetX) < SPRING_SETTLE_THRESHOLD && abs(dragVelocityX) < SPRING_SETTLE_THRESHOLD
            dragYSettled = abs(dragY - dragTargetY) < SPRING_SETTLE_THRESHOLD && abs(dragVelocityY) < SPRING_SETTLE_THRESHOLD
        }
    }
    val pressSettled = abs(offset) < SPRING_SETTLE_THRESHOLD && abs(velocity) < SPRING_SETTLE_THRESHOLD
    if (pressSettled && dragXSettled && dragYSettled) {
        pressAmount = pressTarget
        pressVelocity = 0f
        if (referenceInteractionProfile == 0) {
            dragX = dragTargetX
            dragY = dragTargetY
            dragVelocityX = 0f
            dragVelocityY = 0f
        }
        pressStartedAtNanos = 0L
        return false
    }
    return true
}

internal fun GlassViewController.applyInteractionTransform() {
    if (hasReferenceButtonMotion()) {
        val motion = engine.motion.state
        host.translationX = motion.translationX
        host.translationY = motion.translationY
        host.scaleX = motion.deformationScaleX
        host.scaleY = motion.deformationScaleY
        onInteractionTransformUpdated?.invoke(
            host.translationX,
            host.translationY,
            host.scaleX,
            host.scaleY,
        )
        return
    }
    val interactionScale = interactionScale()
    if (referenceInteractionProfile == 0) {
        val width = host.width.toFloat().coerceAtLeast(1f)
        val height = host.height.toFloat().coerceAtLeast(1f)
        val minDimension = min(width, height)
        val safeDimension = minDimension.coerceAtLeast(1f)
        host.translationX = minDimension * kotlin.math.tanh(0.05f * dragX / safeDimension)
        host.translationY = minDimension * kotlin.math.tanh(0.05f * dragY / safeDimension)
        host.scaleX = interactionScale.first
        host.scaleY = interactionScale.second
    } else {
        // A knob's position is the motion state's, not a fixed zero. This branch
        // used to clear the translation every frame, which is correct for a glass
        // that stays where layout put it and wrong for one that travels: the value,
        // the rail fill and the label all advanced while the lens stayed at the
        // rail's start, because this line rewrote what the spring had produced.
        val kindNow = engine.motion.kindOf()
        val travelling = kindNow == io.github.luckylca.liquidglass.motion.GlassInteractionKind.SLIDER_KNOB ||
            kindNow == io.github.luckylca.liquidglass.motion.GlassInteractionKind.TOGGLE_KNOB ||
            kindNow == io.github.luckylca.liquidglass.motion.GlassInteractionKind.TAB_LENS
        if (travelling && supportsNativeOptics) {
            host.translationX = engine.motion.state.translationX
            host.translationY = engine.motion.state.translationY
        } else {
            host.translationX = 0f
            host.translationY = 0f
        }
        host.scaleX = interactionScale.first
        host.scaleY = interactionScale.second
    }
    onInteractionTransformUpdated?.invoke(
        host.translationX,
        host.translationY,
        host.scaleX,
        host.scaleY,
    )
}

internal fun GlassViewController.hasReferenceButtonMotion(): Boolean =
    referenceInteractionProfile == REFERENCE_PROFILE_BUTTON &&
        supportsNativeOptics &&
        (Build.VERSION.SDK_INT >= 33) &&
        engine.motion.hasInput

/** Matches the View graphics-layer transform in applyInteractionTransform(). */

internal fun GlassViewController.interactionScale(): Pair<Float, Float> {
    if (referenceInteractionProfile in 1..3) {
        // Toggle/slider (pressedScale = 1.5) and tab lens (78/56) share the
        // native DampedDragAnimation / VelocityTracker deformation spring.
        // Reading it keeps both the View layer and the shader sample map in sync.
        if (supportsNativeOptics &&
            (Build.VERSION.SDK_INT >= 33) &&
            engine.motion.hasInput
        ) {
            return Pair(engine.motion.state.deformationScaleX, engine.motion.state.deformationScaleY)
        }
        val progress = maxOf(interactionProgress, pressAmount).coerceIn(0f, 1f)
        val maxScale = if (referenceInteractionProfile == 3) 78f / 56f else 1.5f
        val scale = 1f + (maxScale - 1f) * progress
        return Pair(scale, scale)
    }
    if (referenceInteractionProfile != 0) {
        val scale = 1f + 0.025f * pressAmount
        return Pair(scale, scale)
    }
    val width = host.width.toFloat().coerceAtLeast(1f)
    val height = host.height.toFloat().coerceAtLeast(1f)
    val maxDimension = maxOf(width, height)
    val pressScaleRatio = 4f / 48f
    val scale = 1f + pressScaleRatio * pressAmount
    val distance = sqrt(dragX * dragX + dragY * dragY)
    val angle = kotlin.math.atan2(dragY, dragX)
    val widthHeightCap = min(width / height, 1f)
    val heightWidthCap = min(height / width, 1f)
    return Pair(
        scale + pressScaleRatio * abs(kotlin.math.cos(angle) * distance / maxDimension) * widthHeightCap,
        scale + pressScaleRatio * abs(kotlin.math.sin(angle) * distance / maxDimension) * heightWidthCap,
    )
}

internal fun GlassViewController.springValue(
    start: Float,
    startVelocity: Float,
    target: Float,
    elapsed: Float,
    damping: Float,
): Pair<Float, Float> {
    val omega = sqrt(BUTTON_SPRING_STIFFNESS)
    val omegaD = omega * sqrt(1f - damping * damping)
    val decay = exp(-damping * omega * elapsed)
    val cosWd = cos(omegaD * elapsed)
    val sinWd = sin(omegaD * elapsed)
    val x0 = start - target
    val b0 = (startVelocity + damping * omega * x0) / omegaD
    val offset = x0 * decay * cosWd + b0 * decay * sinWd
    val velocity = -damping * omega * offset + decay * (-x0 * omegaD * sinWd + b0 * omegaD * cosWd)
    return Pair(target + offset, velocity)
}
