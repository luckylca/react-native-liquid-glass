package io.github.luckylca.liquidglass.core.shader

/**
 * The reference optics, evaluated for many shapes in one pass.
 *
 * Nothing here re-implements the optics. The source is derived mechanically from
 * [ReferenceParityGlassShader.SOURCE]: every per-surface uniform becomes an array,
 * every reference to it is indexed by the shape being evaluated, and the single
 * `main` body becomes `shapeSample(fragCoord, shapeIndex)`. The composite of those
 * samples over the scene is the only new code, so what this pass draws is the same
 * maths the per-surface renderer draws - not an approximation of it.
 */
internal object ReferenceParityMultiShapeShader {
    const val MAX_SHAPES = 4

    const val COUNT = "uShapeCount"
    const val PASS_ORIGIN = "uPassOrigin"

    private val DECLARATION = Regex("""uniform\s+(shader|float2|float|float4)\s+(\w+);""")

    /** Child shaders are specific to each shape (the scene shader is shared). */
    private val childShaders: List<String> by lazy {
        DECLARATION.findAll(ReferenceParityGlassShader.SOURCE)
            .map { it.groupValues[1] to it.groupValues[2] }
            .filter { (type, name) -> type == "shader" && name != ReferenceParityGlassShader.CONTENT }
            .map { it.second }
            .toList()
    }

    /** Per-surface parameters in declaration order, as (type, name). */
    val uniforms: List<Pair<String, String>> by lazy {
        DECLARATION.findAll(ReferenceParityGlassShader.SOURCE)
            .map { it.groupValues[1] to it.groupValues[2] }
            .filter { it.first != "shader" }
            .toList()
    }

    val uniformNames: List<String> by lazy { uniforms.map { it.second } }

    val SLOTS: Int by lazy { uniforms.size }

    fun rectName(slot: Int) = "uShapeRect" + slot

    fun slotName(name: String, slot: Int) = name + "_" + slot

    val SOURCE: String by lazy { build() }

    /**
     * AGSL only allows constant indices into uniform arrays, so the shapes are
     * unrolled instead of looped: each slot gets its own scalar uniforms and its
     * own copy of the optics body. Constant indices throughout means no parameter
     * texture and no precision loss - the numbers are exactly what the per-surface
     * renderer sets. Four slots per pass keeps the generated source tractable;
     * more surfaces simply take more passes.
     */
    private fun build(): String {
        val source = ReferenceParityGlassShader.SOURCE
        val mainMarker = source.lastIndexOf("half4 main(float2")
        require(mainMarker > 0) { "reference shader has no main" }
        val head = DECLARATION.replace(source.substring(0, mainMarker), "")
        val afterMain = source.substring(mainMarker)
        val body = afterMain.substring(afterMain.indexOf('{') + 1, afterMain.lastIndexOf('}'))

        // Helper functions read this slot's uniforms directly, so every slot gets its
        // own copy of them with suffixed names. Only the scene binding is shared.
        val helpers = Regex("""\b(?:float|float2|float3|float4|half|half4)\s+(\w+)\s*\(""")
            .findAll(head)
            .map { it.groupValues[1] }
            .filter { name -> uniforms.none { it.second == name } }
            .toList()

        fun rename(text: String, slot: Int): String {
            var out = text
            for ((_, name) in uniforms) {
                out = out.replace(Regex("""\b$name\b"""), slotName(name, slot))
            }
            for (name in childShaders) {
                out = out.replace(Regex("""\b$name\b"""), slotName(name, slot))
            }
            for (name in helpers) {
                out = out.replace(Regex("""\b$name\b"""), slotName(name, slot))
            }
            return out
        }

        return buildString {
            append("uniform shader ").append(ReferenceParityGlassShader.CONTENT).append(";\n")
            append("uniform float2 ").append(PASS_ORIGIN).append(";\n")
            append("uniform int ").append(COUNT).append(";\n")
            for (slot in 0 until MAX_SHAPES) {
                append("uniform float4 ").append(rectName(slot)).append(";\n")
                for (name in childShaders) {
                    append("uniform shader ").append(slotName(name, slot)).append(";\n")
                }
                for ((type, name) in uniforms) {
                    append("uniform ").append(type).append(' ').append(slotName(name, slot)).append(";\n")
                }
            }
            append('\n')
            for (slot in 0 until MAX_SHAPES) {
                append(rename(head, slot))
                append("\nhalf4 shapeSample").append(slot).append("(float2 fragCoord) {\n")
                append(rename(body, slot))
                append("\n}\n")
            }
            append("\nhalf4 main(float2 fragCoord) {\n")
            append("    // Only the glass itself: the live scene is already on screen underneath.\n")
            append("    half4 result = half4(0.0);\n")
            append("    float2 world = fragCoord + ").append(PASS_ORIGIN).append(";\n")
            for (slot in 0 until MAX_SHAPES) {
                append("    if (").append(COUNT).append(" > ").append(slot).append(") {\n")
                append("        float4 rect").append(slot).append(" = ").append(rectName(slot)).append(";\n")
                append("        if (world.x >= rect").append(slot).append(".x && world.y >= rect")
                    .append(slot).append(".y && world.x <= rect").append(slot).append(".z && world.y <= rect")
                    .append(slot).append(".w) {\n")
                append("            half4 layer").append(slot).append(" = shapeSample").append(slot).append("(fragCoord);\n")
                // Shape samples are premultiplied RGBA. SrcOver preserves an
                // earlier surface through transparent G2 corners of a later one.
                append("            result = layer").append(slot).append(" + result * (1.0 - layer").append(slot).append(".a);\n")
                append("        }\n")
                append("    }\n")
            }
            append("    return result;\n")
            append("}\n")
        }
    }

}
