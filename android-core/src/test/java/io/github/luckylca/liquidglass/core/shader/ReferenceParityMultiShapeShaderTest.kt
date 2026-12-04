package io.github.luckylca.liquidglass.core.shader

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReferenceParityMultiShapeShaderTest {

    @Test
    fun overlapping_shape_samples_src_over_instead_of_erasing_transparent_corners() {
        val source = ReferenceParityMultiShapeShader.SOURCE

        assertTrue(
            "premultiplied later samples must composite over earlier glass",
            source.contains("result = layer0 + result * (1.0 - layer0.a);"),
        )
        assertFalse("later shapes must not replace earlier pixels", source.contains("result = layer0;"))
    }

    @Test
    fun each_shape_uses_its_own_reference_mask_shader() {
        val source = ReferenceParityMultiShapeShader.SOURCE

        assertTrue(source.contains("uniform shader g2Mask_0;"))
        assertTrue(source.contains("uniform shader g2Mask_3;"))
        assertTrue(source.contains("g2Mask_0.eval("))
        assertTrue(source.contains("g2Mask_3.eval("))
        assertFalse("the shared shader must not leave an unbound mask name", source.contains("g2Mask.eval("))
    }
}
