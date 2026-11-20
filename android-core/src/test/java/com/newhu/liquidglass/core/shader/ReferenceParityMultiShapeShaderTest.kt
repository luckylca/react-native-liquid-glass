package com.newhu.liquidglass.core.shader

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
}
