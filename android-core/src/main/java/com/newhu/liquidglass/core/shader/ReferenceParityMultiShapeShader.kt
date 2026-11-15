package com.newhu.liquidglass.core.shader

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
    const val MAX_SHAPES = 16

    const val COUNT = "uShapeCount"
    const val RECTS = "uShapeRect"
    const val PASS_ORIGIN = "uPassOrigin"
    const val PARAMETERS = "shapeParams"

    private val DECLARATION = Regex("""uniform\s+(shader|float2|float|float4)\s+(\w+);""")

    /** Per-surface parameters in declaration order, as (type, name). */
    val uniforms: List<Pair<String, String>> by lazy {
        DECLARATION.findAll(ReferenceParityGlassShader.SOURCE)
            .map { it.groupValues[1] to it.groupValues[2] }
            .filter { it.first != "shader" }
            .toList()
    }

    val uniformNames: List<String> by lazy { uniforms.map { it.second } }

    /** Pixels per shape in the parameter texture: one uniform per pixel. */
    val SLOTS: Int by lazy { uniforms.size }

    val SOURCE: String by lazy { build() }

    private fun build(): String {
        val source = ReferenceParityGlassShader.SOURCE
        val mainMarker = source.lastIndexOf("half4 main(float2")
        require(mainMarker > 0) { "reference shader has no main" }
        val head = DECLARATION.replace(source.substring(0, mainMarker), "")
        val afterMain = source.substring(mainMarker)
        val body = afterMain.substring(afterMain.indexOf('{') + 1, afterMain.lastIndexOf('}'))

        return buildString {
            append("uniform shader ").append(ReferenceParityGlassShader.CONTENT).append(";\n")
            append("uniform shader ").append(PARAMETERS).append(";\n")
            append("uniform float2 ").append(PASS_ORIGIN).append(";\n")
            append("uniform int ").append(COUNT).append(";\n")
            append("uniform float4 ").append(RECTS).append('[').append(MAX_SHAPES).append("];\n\n")
            // Every per-surface uniform becomes a plain global. AGSL will not index
            // uniform arrays dynamically, but it does allow dynamic sampling of a
            // shader uniform, so the values arrive from a parameter texture and are
            // written into these globals once per shape.
            for ((type, name) in uniforms) {
                append("$type ").append(name).append(if (type == "float") " = 0.0;\n" else if (type == "float2") " = float2(0.0);\n" else " = float4(0.0);\n")
            }
            append('\n')
            append(head)
            append("\nhalf4 shapeSample(float2 fragCoord, int shapeIndex) {\n")
            for ((index, uniform) in uniforms.withIndex()) {
                val (type, name) = uniform
                append("    half4 slot").append(index).append(" = ").append(PARAMETERS)
                    .append(".eval(float2(float(shapeIndex) * ").append(SLOTS).append(".0 + ")
                    .append(index).append(".0 + 0.5, 0.5));\n")
                val value = when (type) {
                    "float" -> "float(slot" + index + ".r)"
                    "float2" -> "float2(slot" + index + ".rg)"
                    else -> "float4(slot" + index + ")"
                }
                append("    ").append(name).append(" = ").append(value).append(";\n")
            }
            append(body)
            append("\n}\n\n")
            append("half4 main(float2 fragCoord) {\n")
            append("    half4 result = ").append(ReferenceParityGlassShader.CONTENT).append(".eval(fragCoord);\n")
            append("    float2 world = fragCoord + ").append(PASS_ORIGIN).append(";\n")
            append("    for (int i = 0; i < ").append(MAX_SHAPES).append("; i++) {\n")
            append("        if (i >= ").append(COUNT).append(") break;\n")
            append("        float4 rect = ").append(RECTS).append("[i];\n")
            append("        if (world.x < rect.x || world.y < rect.y || world.x > rect.z || world.y > rect.w) continue;\n")
            append("        half4 layer = shapeSample(world, i);\n")
            append("        result = layer + result * (1.0 - layer.a);\n")
            append("    }\n")
            append("    return result;\n")
            append("}\n")
        }
    }
}
