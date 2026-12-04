package io.github.luckylca.liquidglass.optics

import android.graphics.Color
import io.github.luckylca.liquidglass.motion.GlassInteractionKind
import io.github.luckylca.liquidglass.motion.GlassMotionState

/**
 * The one optical material description.
 *
 * Every field maps onto a term the reference actually has. Nothing here is a
 * "looks about right" knob: the parameter names follow the reference's own
 * vocabulary (refraction height, refraction amount, depth effect, dispersion,
 * saturation, highlight style) so a value can be traced back to a source line
 * instead of being tuned by eye against a screenshot.
 *
 * Units are device pixels unless the name says `Dp`. The previous material mixed
 * dp and px between fields, which is how the same material ended up rendering at
 * a different edge softness on a 2.75x screen than on a 3x one.
 */
public class GlassMaterial(
    /** Corner radius in dp. Pass [RADIUS_CAPSULE] for a pill. */
    public val cornerRadiusDp: Float = 24f,

    /**
     * Gaussian sigma for the backdrop blur, in px. Blur happens once, before
     * dispersion, exactly as the reference's colorControls-then-blur ordering.
     */
    public val blurRadiusPx: Float = 20f,

    /**
     * Width of the refracting band along the rim, in px. Inside this band the
     * displacement ramps from the full amount at the edge to zero at the band's
     * inner boundary; deeper than this the glass passes the backdrop straight
     * through. This is the parameter that makes a lens look thick or thin.
     */
    public val refractionHeightPx: Float = 12f,

    /**
     * Peak displacement at the edge, in px, applied along the outward SDF
     * normal. Positive samples farther outward; negative samples toward the
     * surface interior. The reference catalogue uses a negative amount, which
     * pulls the background under the glass from its rim.
     */
    public val refractionAmountPx: Float = 24f,

    /**
     * Adds `normalize(gradient + normalize(centredCoord))` instead of the plain
     * gradient, which tilts the refraction toward the shape's interior the
     * further from the centre a pixel is. This is the reference's depth effect.
     */
    public val depthEffect: Boolean = false,

    /**
     * Seven-tap spectral split along the displacement direction. The reference
     * treats this as a switch (its uniform is compared `> 0.5`), not a strength,
     * so it is a boolean here rather than a 0..1 scalar that silently changes the
     * look at intermediate values.
     */
    public val chromaticAberration: Boolean = false,

    /** Backdrop saturation applied after the blur, matching `vibrancy()` at 1.5. */
    public val saturation: Float = 1.5f,

    /** Backdrop brightness offset, -1..1, matching `colorControls(brightness)`. */
    public val brightness: Float = 0f,

    /** Backdrop contrast, matching `colorControls(contrast)`. */
    public val contrast: Float = 1f,

    /**
     * Straight (non-premultiplied) RGBA tint. Applied as a Hue blend at the tint
     * alpha followed by a 75%-alpha overlay, the reference's two-step
     * `drawRect(tint, Hue)` + `drawRect(tint.copy(alpha = 0.75))`.
     */
    public val tint: Int = Color.TRANSPARENT,

    /**
     * Opaque surface colour drawn over the refracted backdrop before the
     * highlight, matching `onDrawSurface { drawRect(surfaceColor) }`.
     */
    public val surfaceColor: Int = Color.TRANSPARENT,

    /** Rim highlight style: driven by [GlassHighlight]. */
    public val highlightStyle: GlassHighlight = GlassHighlight.Default(),

    /** Highlight thickness in px, i.e. the reference's `Highlight.width` in px. */
    public val highlightWidthPx: Float = 1.5f,

    /** Highlight alpha 0..1, the reference's `Highlight.alpha`. */
    public val highlightAlpha: Float = 1f,

    /** Drop shadow. */
    public val shadow: GlassShadow = GlassShadow.NONE,

    /** Inner shadow. */
    public val innerShadow: GlassInnerShadow = GlassInnerShadow.NONE,

    /** Interaction feel. */
    public val interaction: GlassInteractionKindSpec = GlassInteractionKindSpec.Button,

    /** True for reference button surface: keeps refraction static during press while View scales + glow composites. */
    public val isReferenceButton: Boolean = false,
) {

    public companion object {
        /** Sentinel corner radius meaning "as round as the short axis allows". */
        public const val RADIUS_CAPSULE: Float = -1f

        /**
         * The catalogue button material: vibrancy, 2dp blur, a 12dp/24dp lens.
         * This is `LiquidButton`'s `effects { vibrancy(); blur(2.dp); lens(12.dp, 24.dp) }`
         * with the values resolved at density 1 and scaled by the caller.
         */
        public fun button(density: Float): GlassMaterial = GlassMaterial(
            cornerRadiusDp = RADIUS_CAPSULE,
            blurRadiusPx = 2f * density,
            refractionHeightPx = 12f * density,
            refractionAmountPx = -24f * density,
            depthEffect = false,
            chromaticAberration = false,
            saturation = 1.5f,
            highlightStyle = GlassHighlight.Default(),
            highlightWidthPx = 0.5f * density,
            highlightAlpha = 0.5f,
            shadow = GlassShadow(
                radiusPx = 24f * density,
                offsetYPx = (24f / 6f) * density,
                color = Color.BLACK,
                alpha = 0.1f,
            ),
            interaction = GlassInteractionKindSpec.Button,
        )

        /** The catalogue bottom-tab shell: vibrancy, 8dp blur, 24dp/24dp lens. */
        public fun tabShell(density: Float): GlassMaterial = GlassMaterial(
            cornerRadiusDp = RADIUS_CAPSULE,
            blurRadiusPx = 8f * density,
            refractionHeightPx = 24f * density,
            refractionAmountPx = -24f * density,
            saturation = 1.5f,
            highlightStyle = GlassHighlight.Default(),
            highlightWidthPx = 0.5f * density,
            shadow = GlassShadow(
                radiusPx = 24f * density,
                offsetYPx = (24f / 6f) * density,
                color = Color.BLACK,
                alpha = 0.1f,
            ),
            interaction = GlassInteractionKindSpec.Static,
        )

        /** The catalogue card material: a large radius and a soft blur. */
        public fun card(density: Float): GlassMaterial = GlassMaterial(
            cornerRadiusDp = 28f,
            blurRadiusPx = 20f * density,
            refractionHeightPx = 10f * density,
            refractionAmountPx = -18f * density,
            saturation = 1.5f,
            highlightStyle = GlassHighlight.Default(),
            highlightWidthPx = 0.5f * density,
            shadow = GlassShadow(
                radiusPx = 24f * density,
                offsetYPx = (24f / 6f) * density,
                color = Color.BLACK,
                alpha = 0.1f,
            ),
            interaction = GlassInteractionKindSpec.Static,
        )
    }
}

/** Rim highlight variants, one per reference `HighlightStyle`. */
public sealed interface GlassHighlight {

    /** `HighlightStyle.Default`: white, Plus blend, 45 degree falloff 1. */
    public data class Default(
        public val color: Int = Color.WHITE,
        public val angleDegrees: Float = 45f,
        public val falloff: Float = 1f,
    ) : GlassHighlight

    /** `HighlightStyle.Ambient`: bright side white, dark side dims, SrcOver. */
    public data class Ambient(
        public val intensity: Float = 0.38f,
        public val angleDegrees: Float = 45f,
        public val falloff: Float = 1f,
    ) : GlassHighlight

    /** `HighlightStyle.Plain`: an even stroke at a fixed colour, Plus blend. */
    public data class Plain(
        public val color: Int = Color.argb(97, 255, 255, 255),
    ) : GlassHighlight
}

/** `Shadow(radius, offset = (0, radius/6), color = Black@0.1, alpha)`. */
public class GlassShadow(
    public val radiusPx: Float,
    public val offsetYPx: Float = radiusPx / 6f,
    public val color: Int = Color.argb(26, 0, 0, 0),
    public val alpha: Float = 1f,
) {
    public companion object {
        public val NONE: GlassShadow = GlassShadow(0f)
        public val DEFAULT: GlassShadow = GlassShadow(24f)
    }
}

/** `InnerShadow(radius, offset = (0, radius), color = Black@0.15, alpha)`. */
public class GlassInnerShadow(
    public val radiusPx: Float,
    public val offsetYPx: Float = radiusPx,
    public val color: Int = Color.argb(38, 0, 0, 0),
    public val alpha: Float = 1f,
) {
    public companion object {
        public val NONE: GlassInnerShadow = GlassInnerShadow(0f)
        public val DEFAULT: GlassInnerShadow = GlassInnerShadow(24f)
    }
}

/**
 * Which deformation law a material uses, plus the values that law needs.
 *
 * Kept separate from [GlassMaterial] so a material can be shared between a
 * button and a knob without also sharing their motion.
 */
public sealed interface GlassInteractionKindSpec {

    public data object Static : GlassInteractionKindSpec

    public data object Button : GlassInteractionKindSpec

    /** Toggle knob: 20dp of travel, velocity divided by 50. */
    public data class ToggleKnob(public val travelPx: Float = 20f) : GlassInteractionKindSpec

    /** Slider knob: travel is the track width, velocity divided by 10. */
    public data object SliderKnob : GlassInteractionKindSpec

    /** Tab lens: travel is one tab slot, velocity divided by 10. */
    public data object TabLens : GlassInteractionKindSpec
}

/** Resolves the material's interaction spec to the motion engine's kind. */
public fun GlassInteractionKindSpec.toMotionKind(): GlassInteractionKind = when (this) {
    GlassInteractionKindSpec.Static -> GlassInteractionKind.STATIC
    GlassInteractionKindSpec.Button -> GlassInteractionKind.BUTTON
    is GlassInteractionKindSpec.ToggleKnob -> GlassInteractionKind.TOGGLE_KNOB
    GlassInteractionKindSpec.SliderKnob -> GlassInteractionKind.SLIDER_KNOB
    GlassInteractionKindSpec.TabLens -> GlassInteractionKind.TAB_LENS
}
