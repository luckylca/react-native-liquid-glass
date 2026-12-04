package io.github.luckylca.liquidglass.backdrop.internal

/** Anchor the source crop where a travelling tab lens is actually painted. */
internal object ReferenceTabSampling {
    fun rebase(frame: GlassFrame) {
        if (frame.referenceInteractionProfile != 3) return
        // The View owns travel. Cropping at its original layout position and
        // then asking the shader to sample +travel reads beyond that crop for
        // the second/last tab. Move the crop instead and consume travel once.
        frame.relativeX += frame.layerTranslationXPx
        frame.relativeY += frame.layerTranslationYPx
        frame.layerTranslationXPx = 0f
        frame.layerTranslationYPx = 0f
    }
}
