package io.github.luckylca.liquidglass.backdrop

import kotlin.math.abs

/** Sampling coordinates for travelling lenses must not switch to a clipped crop. */
internal object ReferenceSourceWindowPolicy {
    fun requiresFullSource(profile: Int, press: Float, scaleX: Float, scaleY: Float,
                           offsetX: Float, offsetY: Float): Boolean =
        profile == 1 || profile == 3 ||
            ((profile == 0 || profile == 4) && press > 0.001f) ||
            abs(scaleX - 1f) > 0.001f || abs(scaleY - 1f) > 0.001f ||
            abs(offsetX) > 0.5f || abs(offsetY) > 0.5f
}
