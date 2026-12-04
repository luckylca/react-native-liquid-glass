package io.github.luckylca.liquidglass.rendering

import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.RenderNode
import android.os.Build
import io.github.luckylca.liquidglass.motion.GlassInteractionKind
import io.github.luckylca.liquidglass.motion.GlassMotionDriver
import io.github.luckylca.liquidglass.motion.GlassSprings
import io.github.luckylca.liquidglass.optics.GlassHighlight
import io.github.luckylca.liquidglass.optics.GlassInnerShadow
import io.github.luckylca.liquidglass.optics.GlassInteractionKindSpec
import io.github.luckylca.liquidglass.optics.GlassMaterial
import io.github.luckylca.liquidglass.optics.GlassOpticsShader
import io.github.luckylca.liquidglass.optics.GlassShapeGeometry
import io.github.luckylca.liquidglass.optics.GlassShadow
import io.github.luckylca.liquidglass.optics.GlassSurfaceDescriptor
import io.github.luckylca.liquidglass.optics.toMotionKind

/**
 * One glass surface's engine state, as driven by a host View.
 *
 * This is the seam between the Android View world and the engine. The View keeps
 * its own layout, input and lifecycle; everything optical and everything animated
 * lives here. That split is what lets the engine be tested off-device and what
 * stops a component from growing its own private shader.
 *
 * A host is created once per surface and released when the surface is detached.
 * Nothing in [draw] allocates.
 */
public class GlassSurfaceHost(
    private val density: Float,
) {

    internal val renderer: GlassSurfaceRenderer = GlassSurfaceRenderer()

    internal val descriptor: GlassSurfaceDescriptor = GlassSurfaceDescriptor(
        density = density,
    )

    @Volatile
    public var motion: GlassMotionDriver = GlassMotionDriver(GlassInteractionKind.STATIC, density)
        private set

    /** Diagnostics: dump the resolved uniforms once per bind. Harness only. */
    public fun enableUniformDebug() {
        renderer.glassDebugUniforms = true
    }

    /** Diagnostics: the geometry resolved for the last draw. */
    public var geometry: GlassShapeGeometry? = null
        private set

    /** The recorded scene the surface samples. Owned by the backdrop provider. */
    private var sceneNode: RenderNode? = null
    private var sceneShader: BitmapShader? = null
    private var sceneOriginX = 0f
    private var sceneOriginY = 0f
    private var sceneRevision: Long = -1L

    /** Number of combined RenderEffect chain builds, for accurate telemetry. */
    public val chainEffectCreations: Int
        get() = renderer.chainEffectCreations

    /** True when the last draw actually painted. */
    public var drewLastFrame: Boolean = false
        private set

    /**
     * Called once per animation frame while the motion springs are moving.
     *
     * The driver advances state on the Choreographer, which is the only place that
     * can advance it without a second clock. Without a redraw wired to it the
     * springs ran correctly and nothing on screen changed — the animation existed
     * in memory only.
     */
    public var onMotionFrame: (() -> Unit)? = null

    /** Installs a material. A different interaction kind gets a fresh driver. */
    public fun setMaterial(material: GlassMaterial) {
        descriptor.material = material
        val kind = material.interaction.toMotionKind()
        if (kind != currentKind) {
            motion.stop()
            motion = GlassMotionDriver(kind, density).also { driver ->
                driver.pressedScale = defaultPressedScale(material.interaction)
                if (kind == GlassInteractionKind.BUTTON) {
                    // Match the reference button's under-damped press and optical springs.
                    driver.configureSprings(
                        press = GlassSprings.highlightProgress,
                        optical = GlassSprings.highlightProgress,
                    )
                }
                driver.onFrame = { onMotionFrame?.invoke() }
                driver.onSettled = { onMotionFrame?.invoke() }
            }
            currentKind = kind
        }
        descriptor.motion = motion.state
    }

    private var currentKind: GlassInteractionKind = GlassInteractionKind.STATIC

    private fun defaultPressedScale(spec: GlassInteractionKindSpec): Float = when (spec) {
        is GlassInteractionKindSpec.ToggleKnob -> 1.5f
        GlassInteractionKindSpec.SliderKnob -> 1.5f
        GlassInteractionKindSpec.TabLens -> 78f / 56f
        else -> 1f
    }

    /** Sets the surface size in px. Geometry is re-resolved by the binder on change. */
    public fun setSize(widthPx: Float, heightPx: Float) {
        descriptor.widthPx = widthPx
        descriptor.heightPx = heightPx
        motion.setSize(widthPx, heightPx)
    }

    public fun setCornerRadiusDp(radiusDp: Float) {
        descriptor.cornerRadiusDp = radiusDp
    }

    public fun setContentScale(scaleX: Float, scaleY: Float) {
        descriptor.contentScaleX = scaleX
        descriptor.contentScaleY = scaleY
    }

    public fun setContentOffset(xPx: Float, yPx: Float) {
        descriptor.contentOffsetXPx = xPx
        descriptor.contentOffsetYPx = yPx
    }

    public fun setLayerScale(scaleX: Float, scaleY: Float) {
        descriptor.layerScaleX = scaleX
        descriptor.layerScaleY = scaleY
    }

    public fun setDebugStage(stage: Float) {
        descriptor.debugStage = stage
    }

    public fun setSceneScale(scaleX: Float, scaleY: Float) {
        descriptor.sceneScaleX = scaleX
        descriptor.sceneScaleY = scaleY
    }

    public fun setPressGlow(pressAmount: Float, pressOriginXPx: Float, pressOriginYPx: Float) {
        descriptor.pressAmount = pressAmount
        descriptor.pressOriginXPx = pressOriginXPx
        descriptor.pressOriginYPx = pressOriginYPx
    }

    /**
     * Records the scene this surface samples, and where that scene's origin sits
     * in the surface's own coordinate space.
     */
    public fun setScene(
        node: RenderNode?,
        originX: Float,
        originY: Float,
        backdropAlreadyBlurred: Boolean = false,
        sceneRevision: Long = -1L,
        sceneShader: BitmapShader? = null,
    ) {
        sceneNode = node
        this.sceneShader = sceneShader
        sceneOriginX = originX
        sceneOriginY = originY
        this.sceneRevision = sceneRevision
        descriptor.backdropAlreadyBlurred = backdropAlreadyBlurred
    }

    /** True when a scene is available and the shader can run on this API level. */
    public val canRender: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            sceneNode != null &&
            !renderer.isShaderUnavailable

    /**
     * Draws the surface. Returns false when the caller must fall back, which keeps
     * old devices working instead of drawing nothing.
     */
    public fun draw(canvas: Canvas): Boolean {
        if (descriptor.debugStage == GlassOpticsShader.DebugStage.OUTER_SHADOW) {
            drewLastFrame = true
            return true
        }
        if (!canRender) {
            drewLastFrame = false
            return false
        }
        val node = sceneNode ?: return false
        descriptor.motion = motion.state
        descriptor.layerScaleX = if (descriptor.layerScaleX == 0f) 1f else descriptor.layerScaleX
        descriptor.layerScaleY = if (descriptor.layerScaleY == 0f) 1f else descriptor.layerScaleY
        geometry = resolveGeometry()
        drewLastFrame = renderer.draw(canvas, node, descriptor, sceneOriginX, sceneOriginY, sceneRevision, sceneShader)
        return drewLastFrame
    }

    /**
     * Draws the drop shadow beneath the glass. Split from [draw] because a shadow
     * must composite under the sampled backdrop, which means it cannot live inside
     * the surface's own effect chain.
     */
    public fun drawShadow(canvas: Canvas) {
        renderer.drawOuterShadow(canvas, descriptor)
    }

    public fun release() {
        motion.stop()
        renderer.release()
        sceneNode = null
        sceneShader = null
    }

    /** Resolves the geometry the descriptor currently describes. */
    public fun resolveGeometry(): GlassShapeGeometry = GlassShapeGeometry.of(
        descriptor.widthPx,
        descriptor.heightPx,
        if (descriptor.cornerRadiusDp < 0f) {
            minOf(descriptor.widthPx, descriptor.heightPx) * 0.5f
        } else {
            descriptor.cornerRadiusDp * density
        },
    )

    /**
     * A material resolved from the surface configuration.
     *
     * The Expo bridge still writes a dozen scalar properties on the view
     * controller; rather than rewrite every call site at once, the host accepts
     * them here and builds the one material object the engine understands. Values
     * arrive in the units the properties already used (dp for radii and heights),
     * and are converted once, at this boundary.
     */
    public fun materialFromProperties(
        cornerRadiusDp: Float,
        blurRadiusDp: Float,
        refractionHeightDp: Float,
        refractionAmountDp: Float,
        depthEffect: Boolean,
        chromaticAberration: Boolean,
        saturation: Float,
        brightness: Float,
        contrast: Float,
        tintColor: Int,
        surfaceColor: Int,
        highlightStyle: Int,
        highlightColor: Int,
        highlightFalloff: Float,
        highlightWidthDp: Float,
        highlightAlpha: Float,
        innerShadowAlpha: Float,
        innerShadowRadiusDp: Float,
        outerShadowAlpha: Float,
        outerShadowRadiusDp: Float,
        outerShadowOffsetYDp: Float = outerShadowRadiusDp / 6f,
        interactionProfile: Int,
    ): GlassMaterial {
        val highlight = when (highlightStyle) {
            1 -> GlassHighlight.Ambient(
                intensity = if (highlightAlpha > 0f) highlightAlpha else 0.38f,
            )
            2 -> GlassHighlight.Plain(color = highlightColor)
            else -> GlassHighlight.Default(
                color = highlightColor,
                falloff = highlightFalloff,
            )
        }
        val interaction = when (interactionProfile) {
            1 -> GlassInteractionKindSpec.ToggleKnob(travelPx = 20f * density)
            2 -> GlassInteractionKindSpec.SliderKnob
            3 -> GlassInteractionKindSpec.TabLens
            else -> GlassInteractionKindSpec.Button
        }
        return GlassMaterial(
            cornerRadiusDp = cornerRadiusDp,
            blurRadiusPx = blurRadiusDp * density,
            refractionHeightPx = refractionHeightDp * density,
            // The controller and reference shader use the
            // same signed normal direction. Negating here made the optical renderer
            // sample outward where the reference samples inward for its negative
            // catalogue amount.
            refractionAmountPx = refractionAmountDp * density,
            depthEffect = depthEffect,
            chromaticAberration = chromaticAberration,
            saturation = saturation,
            brightness = brightness,
            contrast = contrast,
            tint = tintColor,
            surfaceColor = surfaceColor,
            highlightStyle = highlight,
            highlightWidthPx = highlightWidthDp * density,
            highlightAlpha = highlightAlpha,
            shadow = if (outerShadowAlpha > 0f && outerShadowRadiusDp > 0f) {
                GlassShadow(
                    radiusPx = outerShadowRadiusDp * density,
                    offsetYPx = outerShadowOffsetYDp * density,
                    color = android.graphics.Color.BLACK,
                    alpha = outerShadowAlpha,
                )
            } else {
                GlassShadow.NONE
            },
            innerShadow = if (innerShadowAlpha > 0f && innerShadowRadiusDp > 0f) {
                GlassInnerShadow(
                    radiusPx = innerShadowRadiusDp * density,
                    alpha = innerShadowAlpha,
                )
            } else {
                GlassInnerShadow.NONE
            },
            interaction = interaction,
            isReferenceButton = (interactionProfile == 4),
        )
    }
}
