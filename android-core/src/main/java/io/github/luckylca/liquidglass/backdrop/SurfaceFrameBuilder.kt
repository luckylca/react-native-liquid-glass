package io.github.luckylca.liquidglass.backdrop
import io.github.luckylca.liquidglass.backdrop.GlassViewController.Companion.REFERENCE_PROFILE_BUTTON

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

/** Package-internal frame sampling helpers; state remains owned by the host. */
internal fun GlassViewController.buildFrame(): GlassFrame {
    val density = host.resources.displayMetrics.density
    val width = host.width.toFloat()
    val height = host.height.toFloat()
    val maxRadius = min(width, height) / 2f
    val cornerRadiusPx = if (cornerRadiusDp < 0f) {
        maxRadius
    } else {
        min(cornerRadiusDp * density, maxRadius)
    }
    val relative = relativeToProvider()
    updateMotion(relative)
    val backdrop = provider
    val recordedOriginX = backdrop?.recordedOriginXFor(host) ?: 0
    val recordedOriginY = backdrop?.recordedOriginYFor(host) ?: 0
    frame.widthPx = width
    frame.heightPx = height
    frame.cornerRadiusPx = cornerRadiusPx
    frame.shapeMaskText = shapeMaskText
    frame.shapeMaskFontSizePx = shapeMaskFontSizeDp * density
    frame.shapeMaskFontWeight = shapeMaskFontWeight
    frame.progressiveBlurIntensity = progressiveBlurIntensity
    frame.densityScale = density
    frame.opticsModel = opticsModel
    frame.dispersion = chromaticAberration
    frame.sdfScaleLens = sdfScaleLens
    frame.blurRadiusPx = blurRadiusDp * density
    frame.backdropAlreadyBlurred = false
    frame.refractionHeightPx = refractionHeightDp * density
    frame.refractionAmountPx = refractionAmountDp * density
    frame.referenceDepthEffect = referenceDepthEffect
    frame.bodyRefractionAmountPx = bodyRefractionAmountDp * density
    frame.contentScaleX = referenceContentScaleX
    frame.contentScaleY = referenceContentScaleY
    frame.contentOffsetXPx = referenceSampleOffsetXDp * density
    frame.contentOffsetYPx = referenceSampleOffsetYDp * density
    // For a value-driven control the press belongs to the motion driver, which
    // integrates it alongside the value. Reading the controller's own press
    // spring here as well would give the same quantity two authors and make the
    // thumb's scale disagree with the rail it magnifies.
    val driverOwnsPress = supportsNativeOptics &&
        (Build.VERSION.SDK_INT >= 33) &&
        referenceInteractionProfile != 0 && engine.motion.hasInput
    frame.interactionProgress = if (driverOwnsPress) {
        engine.motion.state.pressProgress
    } else {
        maxOf(interactionProgress, pressAmount)
    }
    val buttonDriverOwnsMotion = hasReferenceButtonMotion()
    val interactionScale = if (buttonDriverOwnsMotion) {
        Pair(engine.motion.state.deformationScaleX, engine.motion.state.deformationScaleY)
    } else {
        interactionScale()
    }
    if (buttonDriverOwnsMotion) applyInteractionTransform()
    frame.layerScaleX = interactionScale.first
    frame.layerScaleY = interactionScale.second
    // A travelling knob's offset belongs to the motion state, which is the single
    // writer of the value. Reading it here rather than trusting host.translationX
    // means a knob that was never touched still opens at its value: a controlled
    // slider publishes a value during layout, before any gesture exists.
    val motionKind = engine.motion.kindOf()
    // TAB_LENS belongs here with the other travelling knobs: its View moves by the
    // same motion state, and leaving it out pinned the tab lens to the first tab
    // forever — measured on device, native received travel=820.5 while the lens
    // stayed put and the accent copy showed through a glass parked at tab 0.
    val travels = motionKind == io.github.luckylca.liquidglass.motion.GlassInteractionKind.SLIDER_KNOB ||
        motionKind == io.github.luckylca.liquidglass.motion.GlassInteractionKind.TOGGLE_KNOB ||
        motionKind == io.github.luckylca.liquidglass.motion.GlassInteractionKind.TAB_LENS
    if (travels && supportsNativeOptics) {
        host.translationX = engine.motion.state.translationX
        host.translationY = engine.motion.state.translationY
    }
    frame.layerTranslationXPx = host.translationX
    frame.layerTranslationYPx = host.translationY
    frame.saturation = saturation
    frame.brightness = brightness
    frame.contrast = contrast
    frame.tintColor = glassTintColor
    frame.tintAlpha = tintAlpha
    frame.surfaceColor = glassSurfaceColor
    frame.referenceHighlightStyle = referenceHighlightStyle
    frame.referenceHighlightFalloff = referenceHighlightFalloff
    frame.referenceHighlightColor = referenceHighlightColor
    frame.referenceInteractionProfile = referenceInteractionProfile
    // The rail's colour, the thumb's offset and the magnified track all read this
    // one fraction. Taking it from the motion driver keeps them on the same spring
    // as the press: previously the fraction came from a JS shared value and the
    // press from a native spring, so a release animated the two independently and
    // the colour arrived before the thumb.
    frame.referenceToggleFraction = if (supportsNativeOptics &&
        (Build.VERSION.SDK_INT >= 33) &&
        referenceInteractionProfile != 0 && engine.motion.hasInput
    ) {
        engine.motion.state.selectionProgress
    } else {
        referenceToggleFraction
    }
    frame.referenceToggleTrackColorOff = referenceToggleTrackColorOff ?: Color.TRANSPARENT
    frame.referenceToggleTrackColorOn = referenceToggleTrackColorOn ?: Color.TRANSPARENT
    frame.referenceToggleTrackWidthPx = referenceToggleTrackWidthDp * density
    frame.referenceToggleTrackHeightPx = referenceToggleTrackHeightDp * density
    frame.referenceToggleUseSolidBackdropColor = referenceToggleSolidBackdropColor != null
    frame.referenceToggleSolidBackdropColor = referenceToggleSolidBackdropColor ?: Color.TRANSPARENT
    frame.referenceToggleBackdropEnabled = referenceInteractionProfile == 1 &&
        referenceToggleTrackColorOff != null && referenceToggleTrackColorOn != null &&
        referenceToggleTrackWidthDp > 0f && referenceToggleTrackHeightDp > 0f
    frame.referenceOverlayColor = Color.TRANSPARENT
    frame.referenceOverlayAlpha = 0f
    frame.referenceOverlayBlackAlpha = 0f
    frame.chromaticAberration = chromaticAberration
    frame.noiseAlpha = noiseAlpha
    frame.highlightAlpha = if (referenceInteractionProfile == REFERENCE_PROFILE_BUTTON) {
        highlightAlpha
    } else {
        highlightAlpha * (1f + pressAmount * 0.4f)
    }
    frame.specularStrength = specularStrength
    frame.fresnelStrength = fresnelStrength
    frame.innerShadowStrength = innerShadowStrength
    frame.outerShadowAlpha = referenceOuterShadowAlpha
    frame.outerShadowRadiusPx = referenceOuterShadowRadiusDp * density
    frame.outerShadowOffsetYPx = referenceOuterShadowOffsetYDp * density
    frame.highlightWidthPx = highlightWidthDp * density
    if (opticsModel == GlassOpticsModel.REFERENCE_PARITY) {
        val progress = frame.interactionProgress.coerceIn(0f, 1f)
        when (referenceInteractionProfile) {
            1, 2 -> {
                // Toggle and slider backdrops remain at scene coordinates;
                // the reference shader composites their optional scaled
                // track layer independently around the current thumb.
                frame.contentScaleX = 1f
                frame.contentScaleY = 1f
                frame.blurRadiusPx = blurRadiusDp * density * (1f - progress)
                frame.refractionHeightPx *= progress
                frame.refractionAmountPx *= progress
                frame.highlightAlpha = highlightAlpha * progress
                frame.innerShadowStrength *= progress
                // The reference body has surfaceAlpha=0. Its solid white
                // idle pebble is a POST-body SrcOver overlay, fading to
                // zero while pressed, after any backdrop/inner shadow.
                frame.referenceOverlayColor = Color.WHITE
                frame.referenceOverlayAlpha = 1f - progress
                frame.surfaceColor = Color.TRANSPARENT
            }
            3 -> {
                // Both pinned references multiply lens depth/amount by
                // press progress. Full refraction at rest pulled a second
                // copy of the selected glyph into the capsule's top edge.
                frame.blurRadiusPx = 0f
                frame.refractionHeightPx *= progress
                frame.refractionAmountPx *= progress
                frame.highlightAlpha = highlightAlpha * progress
                frame.innerShadowStrength *= progress
                frame.outerShadowAlpha *= progress
                // Reference indicator: 10% theme-aware idle dim overlay
                // fades out, with a 3% black wash fading in on press.
                frame.referenceOverlayColor = glassSurfaceColor
                frame.referenceOverlayAlpha = Color.alpha(glassSurfaceColor) / 255f * (1f - progress)
                frame.referenceOverlayBlackAlpha = 0.03f * progress
                frame.surfaceColor = Color.TRANSPARENT
            }
        }
    }
    frame.displacementOnlyDebug = displacementOnlyDebug
    frame.sdfDisplacementMapDebug = sdfDisplacementMapDebug
    frame.lightAngleDegrees = lightAngleDegrees
    frame.pressAmount = if (buttonDriverOwnsMotion) engine.motion.state.pressProgress else pressAmount
    frame.pressX = if (referenceInteractionProfile == REFERENCE_PROFILE_BUTTON) forwardedPointerX else pressX
    frame.pressY = if (referenceInteractionProfile == REFERENCE_PROFILE_BUTTON) forwardedPointerY else pressY
    frame.relativeX = relative[0] - recordedOriginX
    frame.relativeY = relative[1] - recordedOriginY
    frame.motionX = motionX ?: derivedMotionX
    frame.motionY = motionY ?: derivedMotionY
    return frame
}

internal fun GlassViewController.updateMotion(relative: FloatArray) {
    val now = System.nanoTime()
    val previousX = previousRelativeX
    val previousY = previousRelativeY
    val elapsedSeconds = (now - previousMotionAtNanos) / 1_000_000_000f
    if (previousX != null && previousY != null &&
        (abs(relative[0] - previousX) > 0.5f || abs(relative[1] - previousY) > 0.5f)
    ) {
        // Cropped providers need a new recording when the consumer moves.
        // Full-scene providers (the Expo/RN host) only need new sampling
        // coordinates, so avoid an otherwise redundant full-page re-record.
        val backdrop = provider
        if (!continuousBackdrop && backdrop?.requiresCaptureOnConsumerMovement == true) {
            backdrop.requestCaptureFrame()
        }
    }
    if (previousX != null && previousY != null && elapsedSeconds in 0.004f..0.12f) {
        val density = host.resources.displayMetrics.density.coerceAtLeast(1f)
        val targetX = (((relative[0] - previousX) / density) / elapsedSeconds / 1800f).coerceIn(-1f, 1f)
        val targetY = (((relative[1] - previousY) / density) / elapsedSeconds / 1800f).coerceIn(-1f, 1f)
        derivedMotionX = derivedMotionX * 0.62f + targetX * 0.38f
        derivedMotionY = derivedMotionY * 0.62f + targetY * 0.38f
    } else if (elapsedSeconds > 0.12f || previousX == null) {
        derivedMotionX = 0f
        derivedMotionY = 0f
    }
    previousRelativeX = relative[0]
    previousRelativeY = relative[1]
    previousMotionAtNanos = now
}

internal fun GlassViewController.relativeToProvider(): FloatArray {
    val backdrop = provider
    if (backdrop == null) {
        relativePosition[0] = 0f
        relativePosition[1] = 0f
        return relativePosition
    }
    val previousX = relativePosition[0]
    val previousY = relativePosition[1]
    LiquidGlassPerfTelemetry.geometryLookup()
    // Keep the consumer's layout origin separate from its own optical
    // press matrix. The shader maps samples through that matrix itself so
    // the sampled scene stays fixed while the glass layer grows.
    locationInWindowWithoutHostTransform(host, locationSelf)
    LiquidGlassPerfTelemetry.geometryLookup()
    backdrop.getCachedSourceWindowOrigin(locationProvider)
    relativePosition[0] = (locationSelf[0] - locationProvider[0]).toFloat()
    relativePosition[1] = (locationSelf[1] - locationProvider[1]).toFloat()
    if (previousX != relativePosition[0] || previousY != relativePosition[1]) {
        if (!continuousBackdrop) {
            backdrop.onConsumerGeometryChanged(
                host,
                relativePosition[0].toInt(),
                relativePosition[1].toInt(),
            )
        }
    }
    return relativePosition
}

internal fun GlassViewController.locationInWindowWithoutHostTransform(view: View, out: IntArray) {
    val parent = view.parent as? View
    if (parent == null) {
        view.getLocationInWindow(out)
        return
    }
    parentToWindow.reset()
    parent.transformMatrixToGlobal(parentToWindow)
    layoutOriginInWindow[0] = (view.left - parent.scrollX).toFloat()
    layoutOriginInWindow[1] = (view.top - parent.scrollY).toFloat()
    parentToWindow.mapPoints(layoutOriginInWindow)
    out[0] = kotlin.math.round(layoutOriginInWindow[0]).toInt()
    out[1] = kotlin.math.round(layoutOriginInWindow[1]).toInt()
}
