package com.newhu.liquidglass.motion

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh

/**
 * The complete animation state of one glass surface.
 *
 * Every field has exactly one owner: this object, advanced by [GlassMotionDriver]
 * on the render thread's frame callback. No other layer re-animates these
 * numbers. The previous engine had Reanimated advancing `progress` on the JS UI
 * runtime *and* `GlassViewController` advancing its own closed-form press spring
 * over the same quantity, so a single tap produced two superimposed easings and
 * the release lagged by a frame.
 *
 * Layout fields feed the RenderNode position. Optics fields feed the shader
 * uniforms. They advance under the same timestamp, which is what keeps the
 * silhouette and its refraction from desynchronising by a frame.
 */
public class GlassMotionState {

    /** Layout: translation of the surface from its resting position, in px. */
    public var translationX: Float = 0f
    public var translationY: Float = 0f

    /** Layout: scale applied around the surface centre (the spring value). */
    public var scaleX: Float = 1f
    public var scaleY: Float = 1f

    /**
     * The deformation's own scale, resolved by [InteractionDeformation].
     *
     * Separate from [scaleX] / [scaleY] because a button's scale is not a spring:
     * the reference derives it from press progress plus the directional stretch,
     * while the knobs own a real scale spring. Keeping both lets the renderer apply
     * whichever the interaction kind produced without guessing.
     */
    public var deformationScaleX: Float = 1f
    public var deformationScaleY: Float = 1f

    /** Pointer-relative deformation amount, 0..1, driven by [pressProgress]. */
    public var pressProgress: Float = 0f

    /** Selection progress for controls whose lens moves between slots, 0..1. */
    public var selectionProgress: Float = 0f

    /**
     * Scale of the *track* as sampled by a travelling knob, x and y.
     *
     * Reference `LiquidToggle` / `LiquidSlider` composite a scaled copy of the track
     * into the knob's backdrop rather than sampling the raw scene, which is what
     * makes the thumb look like a lens over a magnified rail instead of a plain
     * bubble. Both are 1 at rest for non-knob kinds.
     */
    public var trackSampleScaleX: Float = 1f
    public var trackSampleScaleY: Float = 1f

    /**
     * True when the shader, not the canvas, places the travelling element.
     *
     * Reference `LiquidToggle` keeps its thumb View at the rail's start and moves the
     * *sampled* track under it as the fraction changes, so the thumb's screen position
     * and the part of the rail it refracts stay together. Translating the node as well
     * would move the thumb twice, so the canvas must skip the translation for these
     * kinds and let the shader's own offset do the work.
     */
    public var travelsInShader: Boolean = false

    /** Optical state, 0..1. Feeds refraction height, dispersion and rim light. */
    public var opticalProgress: Float = 0f

    /** Pointer position in shape-local px, already clamped to bounds. */
    public var pointerX: Float = 0f
    public var pointerY: Float = 0f

    /** Pointer velocity in px/s, used for the velocity-driven stretch. */
    public var velocityX: Float = 0f
    public var velocityY: Float = 0f

    /** True while any spring is still moving; used to stop the frame callback. */
    public var isSettled: Boolean = true

    public fun reset() {
        translationX = 0f
        translationY = 0f
        scaleX = 1f
        scaleY = 1f
        deformationScaleX = 1f
        deformationScaleY = 1f
        pressProgress = 0f
        selectionProgress = 0f
        trackSampleScaleX = 1f
        trackSampleScaleY = 1f
        travelsInShader = false
        opticalProgress = 0f
        pointerX = 0f
        pointerY = 0f
        velocityX = 0f
        velocityY = 0f
        isSettled = true
    }

    public fun copyFrom(other: GlassMotionState) {
        translationX = other.translationX
        translationY = other.translationY
        scaleX = other.scaleX
        scaleY = other.scaleY
        deformationScaleX = other.deformationScaleX
        deformationScaleY = other.deformationScaleY
        pressProgress = other.pressProgress
        selectionProgress = other.selectionProgress
        opticalProgress = other.opticalProgress
        pointerX = other.pointerX
        pointerY = other.pointerY
        velocityX = other.velocityX
        velocityY = other.velocityY
        isSettled = other.isSettled
    }
}

/**
 * Which deformation law a surface follows.
 *
 * These are not cosmetic presets. Each one reuses the same spring table but
 * combines the outputs differently, because the reference's button, toggle,
 * slider and tab genuinely move differently: a button translates its whole body
 * toward the finger with a tanh falloff and stretches along the pointer angle,
 * while a slider knob pins its travel to the track value and only stretches.
 */
public enum class GlassInteractionKind {
    /** No interaction; the surface may still animate its material. */
    STATIC,

    /** Reference `LiquidButton`: tanh translation + angular stretch. */
    BUTTON,

    /** Reference `LiquidToggle` knob: value-travelled, velocity-sheared. */
    TOGGLE_KNOB,

    /** Reference `LiquidSlider` knob: value-travelled, velocity-sheared (softer). */
    SLIDER_KNOB,

    /** Reference `LiquidBottomTabs` lens: value-travelled across tabs. */
    TAB_LENS,
}

/**
 * Resolved deformation for one frame, ready to be applied to the RenderNode.
 *
 * [LayerTransform] is what actually gets written to the render node; keeping it
 * a separate value type means the arithmetic can be tested without a View.
 */
public class LayerTransform(
    public var translationX: Float = 0f,
    public var translationY: Float = 0f,
    public var scaleX: Float = 1f,
    public var scaleY: Float = 1f,
) {
    public fun reset() {
        translationX = 0f
        translationY = 0f
        scaleX = 1f
        scaleY = 1f
    }
}

/**
 * Turns a [GlassMotionState] into a concrete layer transform.
 *
 * Every formula here is transcribed from the pinned reference. The comments name
 * the source constant so a future change can be checked against the reference
 * rather than against a screenshot.
 */
public object InteractionDeformation {

    /** Reference `LiquidButton`: `initialDerivative = 0.05f`. */
    private const val BUTTON_DRAG_DERIVATIVE = 0.05f

    /** Reference `LiquidButton`: press grows the body by 4dp of its own height. */
    private const val BUTTON_PRESS_GROWTH_DP = 4f

    /** Reference toggle knob: velocity divisor 50, shear 0.75 / 0.25. */
    private const val TOGGLE_VELOCITY_DIVISOR = 50f

    /** Reference slider and tab lens: velocity divisor 10. */
    private const val KNOB_VELOCITY_DIVISOR = 10f

    /** Reference `DampedDragAnimation(pressedScale = 1.5f)` on both knobs. */
    private const val KNOB_PRESSED_SCALE = 1.5f

    /** Reference `LiquidBottomTabs`: pressed scale is 78/56. */
    private const val TAB_PRESSED_SCALE = 78f / 56f

    /**
     * Writes the layer transform for [state] into [out].
     *
     * [width] and [height] are the surface size in px, [density] is used to turn
     * the 4dp press growth into pixels. [valueTravel] is the distance the lens
     * has travelled from the start of its track (only used by the travelling
     * kinds), in px.
     */
    public fun apply(
        state: GlassMotionState,
        kind: GlassInteractionKind,
        width: Float,
        height: Float,
        density: Float,
        valueTravel: Float,
        out: LayerTransform,
        trackLength: Float = 0f,
    ) {
        out.reset()
        if (width <= 0f || height <= 0f) return
        when (kind) {
            GlassInteractionKind.STATIC -> Unit

            GlassInteractionKind.BUTTON -> applyButton(state, width, height, density, out)

            GlassInteractionKind.TOGGLE_KNOB -> applyTravellingKnob(
                state,
                width,
                height,
                valueTravel,
                pressedScale = KNOB_PRESSED_SCALE,
                velocityDivisor = TOGGLE_VELOCITY_DIVISOR,
                out = out,
            )

            GlassInteractionKind.SLIDER_KNOB -> {
                applyTravellingKnob(
                    state,
                    width,
                    height,
                    valueTravel,
                    pressedScale = KNOB_PRESSED_SCALE,
                    velocityDivisor = KNOB_VELOCITY_DIVISOR,
                    out = out,
                )
                // Reference `LiquidSlider` centres its knob on the value and then clamps
                // the travel so the knob cannot hang off either end of the rail:
                //   (-size/2 + trackWidth * progress).coerceIn(-size/4, trackWidth - 3*size/4)
                // The knob's View sits at -size/2, so the first term is already what
                // applyTravellingKnob produced; only the clamp is missing. Applying it
                // here keeps the position authoritative in one place instead of having
                // JS clamp a number the spring then integrates past.
                if (trackLength > 0f) {
                    out.translationX = out.translationX.coerceIn(
                        -width / 4f,
                        trackLength - width * 3f / 4f,
                    )
                }
            }

            GlassInteractionKind.TAB_LENS -> applyTravellingKnob(
                state,
                width,
                height,
                valueTravel,
                pressedScale = TAB_PRESSED_SCALE,
                velocityDivisor = KNOB_VELOCITY_DIVISOR,
                out = out,
            )
        }
    }

    /**
     * Reference `LiquidButton.layerBlock`, in order:
     *
     *  scale        = lerp(1, 1 + 4dp/height, pressProgress)
     *  translationX = minDim * tanh(0.05 * offsetX / minDim)
     *  scaleX      += maxDragScale * |cos(angle) * offsetX / maxDim| * min(w/h, 1)
     *
     * The tanh is why a hard drag cannot fling the body arbitrarily far: the
     * translation saturates at the surface's own size no matter how far the
     * finger travels. A plain clamp would look like a wall; tanh keeps the
     * response smooth all the way to the limit.
     */
    private fun applyButton(
        state: GlassMotionState,
        width: Float,
        height: Float,
        density: Float,
        out: LayerTransform,
    ) {
        val minDimension = min(width, height).coerceAtLeast(1f)
        val maxDimension = max(width, height).coerceAtLeast(1f)
        val press = state.pressProgress.coerceIn(0f, 1f)
        val growth = BUTTON_PRESS_GROWTH_DP * density
        val scale = 1f + (growth / height) * press

        val offsetX = state.pointerX
        val offsetY = state.pointerY
        out.translationX = minDimension * tanh(BUTTON_DRAG_DERIVATIVE * offsetX / minDimension)
        out.translationY = minDimension * tanh(BUTTON_DRAG_DERIVATIVE * offsetY / minDimension)

        val maxDragScale = growth / height
        val angle = atan2(offsetY, offsetX)
        out.scaleX = scale +
            maxDragScale * abs(cos(angle) * offsetX / maxDimension) * min(width / height, 1f)
        out.scaleY = scale +
            maxDragScale * abs(sin(angle) * offsetY / maxDimension) * min(height / width, 1f)
    }

    /**
     * Reference knob `layerBlock`, shared by toggle, slider and tab lens:
     *
     *  scaleX  = pressedScale
     *  shear   = velocity / divisor
     *  scaleX /= 1 - clamp(shear * 0.75, -0.2, 0.2)
     *  scaleY *= 1 - clamp(shear * 0.25, -0.2, 0.2)
     *
     * The divisor is what separates the controls: a toggle moves 20dp so its
     * velocity is divided by 50, a slider's normalised value by 10. Using one
     * divisor for both makes one of them either dead or rubbery.
     */
    private fun applyTravellingKnob(
        state: GlassMotionState,
        width: Float,
        height: Float,
        valueTravel: Float,
        pressedScale: Float,
        velocityDivisor: Float,
        out: LayerTransform,
    ) {
        out.translationX = valueTravel
        val press = state.pressProgress.coerceIn(0f, 1f)
        val scale = 1f + (pressedScale - 1f) * press
        val shear = state.velocityX / velocityDivisor
        val shearX = (shear * 0.75f).coerceIn(-0.2f, 0.2f)
        val shearY = (shear * 0.25f).coerceIn(-0.2f, 0.2f)
        out.scaleX = scale / (1f - shearX)
        out.scaleY = scale * (1f - shearY)
    }

    /**
     * The knob's sampled backdrop is a scaled copy of the track, not the raw
     * scene. Reference `LiquidToggle`: scaleX = lerp(2/3, 0.75, progress),
     * scaleY = lerp(0, 0.75, progress). At rest the track has no vertical extent
     * in the knob's sample, which is why the knob reads as a detached bubble.
     */
    public fun toggleTrackSampleScale(pressProgress: Float): Pair<Float, Float> {
        val press = pressProgress.coerceIn(0f, 1f)
        return Pair(lerp(2f / 3f, 0.75f, press), lerp(0f, 0.75f, press))
    }

    /** Reference `LiquidSlider`: scaleX = lerp(2/3, 1, progress), scaleY = lerp(0, 1, progress). */
    public fun sliderTrackSampleScale(pressProgress: Float): Pair<Float, Float> {
        val press = pressProgress.coerceIn(0f, 1f)
        return Pair(lerp(2f / 3f, 1f, press), lerp(0f, 1f, press))
    }

    private fun lerp(start: Float, stop: Float, fraction: Float): Float =
        start + (stop - start) * fraction
}
