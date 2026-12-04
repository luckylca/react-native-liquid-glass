package io.github.luckylca.liquidglass.optics

import android.graphics.Color
import android.graphics.RuntimeShader
import io.github.luckylca.liquidglass.motion.GlassMotionState

/**
 * Everything one glass surface needs in order to draw, resolved once per change.
 *
 * This is the scene-side counterpart of [GlassMaterial]: the material says what
 * the glass is made of, a descriptor says where it is and what it is animating
 * over. The renderer turns the pair into uniforms; nothing else has to know the
 * shader's argument names.
 */
public class GlassSurfaceDescriptor(
    public var widthPx: Float = 0f,
    public var heightPx: Float = 0f,
    public var cornerRadiusDp: Float = GlassMaterial.RADIUS_CAPSULE,
    public var density: Float = 1f,
    public var material: GlassMaterial = GlassMaterial(),
    public var motion: GlassMotionState = GlassMotionState(),
    public var contentScaleX: Float = 1f,
    public var contentScaleY: Float = 1f,
    public var contentOffsetXPx: Float = 0f,
    public var contentOffsetYPx: Float = 0f,
    public var layerScaleX: Float = 1f,
    public var layerScaleY: Float = 1f,
    /** True when the supplied scene node already contains the material blur. */
    public var backdropAlreadyBlurred: Boolean = false,
    public var debugStage: Float = GlassOpticsShader.DebugStage.FINAL,
    public var pressOriginXPx: Float = 0f,
    public var pressOriginYPx: Float = 0f,
    public var pressAmount: Float = 0f,
    /** Scene-sampling compensation for a View-scaled glass (reference buttons). */
    public var sceneScaleX: Float = 1f,
    public var sceneScaleY: Float = 1f,
)

/**
 * Binds a [GlassSurfaceDescriptor] onto a [RuntimeShader].
 *
 * Two rules matter for performance:
 *
 *  - The shader object is reused across frames. A `RuntimeShader` compiles when
 *    it is constructed, so creating one per draw is a per-frame compile; the
 *    previous engine did exactly that in its per-surface path.
 *
 *  - Geometry uniforms are only written when the resolved geometry actually
 *    changed. [GlassShapeGeometry.of] is cached behind an equality check for the
 *    same reason: the G2 corner solve is a cubic and a quartic root, and doing it
 *    every frame for every surface is pure waste once the size is stable.
 *
 * One binder instance belongs to one surface. Sharing the cache process-wide
 * would make every size change invalidate every other surface's corner solve,
 * which on a scrolling page is once per frame per surface.
 */
internal class GlassUniformBinder {

    private var cachedWidth = Float.NaN
    private var cachedHeight = Float.NaN
    private var cachedRadius = Float.NaN
    private var cachedGeometry: GlassShapeGeometry? = null

    /**
     * Bumped whenever the cached geometry is replaced. The uniform upload is
     * gated on this rather than on object identity, because [geometry] returns
     * the same instance every frame once the size is stable and a fresh one only
     * when it is not.
     */
    private var geometryGeneration: Long = 0
    private var uploadedGeneration: Long = -1
    private var uploadedShadowGeneration: Long = -1
    private var uploadedShader: RuntimeShader? = null
    private var uploadedShadowShader: RuntimeShader? = null

    private val controlPoints = FloatArray(20)
    internal var controlPointUploadCount: Long = 0L
        private set

    /** Resolves and caches the geometry for a size and radius. */
    fun geometry(width: Float, height: Float, radius: Float): GlassShapeGeometry {
        val cached = cachedGeometry
        if (cached != null && cachedWidth == width && cachedHeight == height && cachedRadius == radius) {
            return cached
        }
        val resolved = GlassShapeGeometry.of(width, height, radius)
        cachedWidth = width
        cachedHeight = height
        cachedRadius = radius
        cachedGeometry = resolved
        geometryGeneration++
        return resolved
    }

    /** Radius in px for a material whose radius is expressed in dp, or a capsule. */
    fun radiusPx(descriptor: GlassSurfaceDescriptor): Float {
        val declared = descriptor.cornerRadiusDp
        if (declared == GlassMaterial.RADIUS_CAPSULE || declared < 0f) {
            return minOf(descriptor.widthPx, descriptor.heightPx) * 0.5f
        }
        return declared * descriptor.density
    }

    /**
     * Writes every uniform. [originX] / [originY] are the surface's top-left in
     * the coordinate space the content shader samples in.
     */
    fun bind(
        shader: RuntimeShader,
        descriptor: GlassSurfaceDescriptor,
        originX: Float,
        originY: Float,
        sceneOriginX: Float = 0f,
        sceneOriginY: Float = 0f,
        forceControlPoints: Boolean = false,
    ) {
        val geometry = geometry(descriptor.widthPx, descriptor.heightPx, radiusPx(descriptor))
        val material = descriptor.material
        val motion = descriptor.motion

        shader.setFloatUniform(GlassOpticsShader.ORIGIN, originX, originY)
        shader.setFloatUniform(GlassOpticsShader.SCENE_ORIGIN, sceneOriginX, sceneOriginY)
        shader.setFloatUniform(GlassOpticsShader.SCENE_SCALE, descriptor.sceneScaleX, descriptor.sceneScaleY)
        shader.setFloatUniform(GlassOpticsShader.RADIUS, geometry.radiusPx)
        shader.setFloatUniform(GlassOpticsShader.HALF_SIZE, descriptor.widthPx * 0.5f, descriptor.heightPx * 0.5f)
        shader.setFloatUniform(
            GlassOpticsShader.CONTENT_SCALE,
            descriptor.contentScaleX,
            descriptor.contentScaleY,
        )
        shader.setFloatUniform(
            GlassOpticsShader.CONTENT_OFFSET,
            descriptor.contentOffsetXPx,
            descriptor.contentOffsetYPx,
        )
        shader.setFloatUniform(
            GlassOpticsShader.LAYER_SCALE,
            descriptor.layerScaleX.coerceAtLeast(1e-4f),
            descriptor.layerScaleY.coerceAtLeast(1e-4f),
        )

        shader.setFloatUniform(GlassOpticsShader.REFRACTION_HEIGHT, material.refractionHeightPx)
        shader.setFloatUniform(GlassOpticsShader.REFRACTION_AMOUNT, material.refractionAmountPx)
        shader.setFloatUniform(GlassOpticsShader.DEPTH_EFFECT, if (material.depthEffect) 1f else 0f)
        shader.setFloatUniform(GlassOpticsShader.DISPERSION, if (material.chromaticAberration) 1f else 0f)
        shader.setFloatUniform(
            GlassOpticsShader.INTERACTION_PROGRESS,
            if (material.isReferenceButton) 0f else motion.opticalProgress,
        )

        shader.setFloatUniform(GlassOpticsShader.BRIGHTNESS, material.brightness)
        shader.setFloatUniform(GlassOpticsShader.CONTRAST, material.contrast)
        shader.setFloatUniform(GlassOpticsShader.SATURATION, material.saturation)
        setColor(shader, GlassOpticsShader.TINT, material.tint)
        setColor(shader, GlassOpticsShader.SURFACE_COLOR, material.surfaceColor)

        bindHighlight(shader, material)
        bindInnerShadow(shader, material)

        shader.setFloatUniform(GlassOpticsShader.DEBUG_STAGE, descriptor.debugStage)

        // Only upload the corner solve when the geometry changed; the corner
        // points are a pure function of size and radius, so re-sending them every
        // frame is 20 uniform writes for a value that has not moved. Shared
        // template shaders pass [forceControlPoints = true] so switching surfaces
        // never leaves stale corner points behind.
        if (forceControlPoints || shader !== uploadedShader || geometryGeneration != uploadedGeneration) {
            uploadControlPoints(shader, geometry)
            uploadedGeneration = geometryGeneration
            uploadedShader = shader
        }
    }

    private fun uploadControlPoints(shader: RuntimeShader, geometry: GlassShapeGeometry) {
        geometry.copyControlPointsInto(controlPoints)
        for (index in 0 until 10) {
            shader.setFloatUniform(
                GlassOpticsShader.G2_POINTS[index],
                controlPoints[index * 2],
                controlPoints[index * 2 + 1],
            )
        }
        controlPointUploadCount++
    }

    private fun bindHighlight(shader: RuntimeShader, material: GlassMaterial) {
        val width = material.highlightWidthPx
        shader.setFloatUniform(GlassOpticsShader.HIGHLIGHT_WIDTH, width)
        shader.setFloatUniform(GlassOpticsShader.HIGHLIGHT_ALPHA, material.highlightAlpha)
        when (val highlight = material.highlightStyle) {
            is GlassHighlight.Default -> {
                shader.setFloatUniform(GlassOpticsShader.HIGHLIGHT_STYLE, 0f)
                setColor(shader, GlassOpticsShader.HIGHLIGHT_COLOR, highlight.color)
                shader.setFloatUniform(
                    GlassOpticsShader.HIGHLIGHT_ANGLE,
                    Math.toRadians(highlight.angleDegrees.toDouble()).toFloat(),
                )
                shader.setFloatUniform(GlassOpticsShader.HIGHLIGHT_FALLOFF, highlight.falloff)
            }

            is GlassHighlight.Ambient -> {
                shader.setFloatUniform(GlassOpticsShader.HIGHLIGHT_STYLE, 1f)
                setColor(shader, GlassOpticsShader.HIGHLIGHT_COLOR, Color.WHITE)
                shader.setFloatUniform(
                    GlassOpticsShader.HIGHLIGHT_ANGLE,
                    Math.toRadians(highlight.angleDegrees.toDouble()).toFloat(),
                )
                shader.setFloatUniform(GlassOpticsShader.HIGHLIGHT_FALLOFF, highlight.falloff)
            }

            is GlassHighlight.Plain -> {
                shader.setFloatUniform(GlassOpticsShader.HIGHLIGHT_STYLE, 2f)
                setColor(shader, GlassOpticsShader.HIGHLIGHT_COLOR, highlight.color)
                shader.setFloatUniform(GlassOpticsShader.HIGHLIGHT_ANGLE, 0f)
                shader.setFloatUniform(GlassOpticsShader.HIGHLIGHT_FALLOFF, 1f)
            }
        }
    }

    private fun bindInnerShadow(shader: RuntimeShader, material: GlassMaterial) {
        val inner = material.innerShadow
        val alpha = if (inner.radiusPx > 0.0005f) inner.alpha else 0f
        shader.setFloatUniform(
            GlassOpticsShader.INNER_SHADOW,
            alpha,
            inner.radiusPx,
            inner.offsetYPx,
            0f,
        )
    }

    /**
     * Writes a colour uniform as normalized components.
     *
     * The uniforms are declared `float4`, not `layout(color)`, on purpose. A
     * `layout(color)` uniform is converted by the framework into the surface's
     * colour space, and the reference's arithmetic is all done in the sRGB values
     * the caller passed in — mixing the two would make the tint and highlight
     * subtly different from the specification on a wide-gamut display. Taking the
     * eight-bit components as ratios keeps the numbers the reference uses.
     */
    private fun setColor(shader: RuntimeShader, name: String, color: Int) {
        shader.setFloatUniform(
            name,
            Color.red(color) / 255f,
            Color.green(color) / 255f,
            Color.blue(color) / 255f,
            Color.alpha(color) / 255f,
        )
    }

    /** Binds geometry and Gaussian drop-shadow uniforms for the outer shadow shader. */
    fun bindOuterShadow(
        shader: RuntimeShader,
        descriptor: GlassSurfaceDescriptor,
        forceControlPoints: Boolean = false,
    ): GlassShapeGeometry {
        val geometry = geometry(descriptor.widthPx, descriptor.heightPx, radiusPx(descriptor))
        val shadow = descriptor.material.shadow
        shader.setFloatUniform(GlassOpticsShader.ORIGIN, 0f, 0f)
        shader.setFloatUniform(GlassOpticsShader.RADIUS, geometry.radiusPx)
        shader.setFloatUniform(GlassOpticsShader.HALF_SIZE, descriptor.widthPx * 0.5f, descriptor.heightPx * 0.5f)
        shader.setFloatUniform(
            GlassOpticsShader.OUTER_SHADOW,
            shadow.alpha.coerceIn(0f, 1f),
            shadow.radiusPx,
            shadow.offsetYPx,
            0f,
        )
        setColor(shader, GlassOpticsShader.OUTER_SHADOW_COLOR, shadow.color)
        if (forceControlPoints || shader !== uploadedShadowShader || geometryGeneration != uploadedShadowGeneration) {
            uploadControlPoints(shader, geometry)
            uploadedShadowGeneration = geometryGeneration
            uploadedShadowShader = shader
        }
        return geometry
    }

    /** Binds geometry and pointer-glow uniforms for reference buttons. */
    fun bindPressGlow(shader: RuntimeShader, descriptor: GlassSurfaceDescriptor) {
        val geometry = geometry(descriptor.widthPx, descriptor.heightPx, radiusPx(descriptor))
        shader.setFloatUniform(GlassOpticsShader.ORIGIN, 0f, 0f)
        shader.setFloatUniform(GlassOpticsShader.RADIUS, geometry.radiusPx)
        shader.setFloatUniform(GlassOpticsShader.HALF_SIZE, descriptor.widthPx * 0.5f, descriptor.heightPx * 0.5f)
        val radius = minOf(descriptor.widthPx, descriptor.heightPx) * 1.5f
        shader.setFloatUniform(
            GlassOpticsShader.PRESS_GLOW,
            descriptor.pressAmount.coerceIn(0f, 1f),
            radius,
            descriptor.pressOriginXPx - descriptor.widthPx * 0.5f,
            descriptor.pressOriginYPx - descriptor.heightPx * 0.5f,
        )
        uploadControlPoints(shader, geometry)
    }

    /** Clears the geometry cache; called when a shader is released. */
    fun invalidate() {
        cachedGeometry = null
        cachedWidth = Float.NaN
        cachedHeight = Float.NaN
        cachedRadius = Float.NaN
        geometryGeneration = 0
        uploadedGeneration = -1
        uploadedShadowGeneration = -1
        uploadedShader = null
        uploadedShadowShader = null
    }
}
