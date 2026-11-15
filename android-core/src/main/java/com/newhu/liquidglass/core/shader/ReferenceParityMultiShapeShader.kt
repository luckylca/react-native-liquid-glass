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

    private val DECLARATION = Regex("""uniform\s+(shader|float2|float|float4)\s+(\w+);""")

    /** Uniform names in declaration order, as they appear in the generated source. */
    val uniformNames: List<String> by lazy {
        DECLARATION.findAll(ReferenceParityGlassShader.SOURCE)
            .map { it.groupValues[2] }
            .filter { it != ReferenceParityGlassShader.CONTENT }
            .toList()
    }

    val SOURCE: String by lazy { build() }

    private fun build(): String {
        val source = ReferenceParityGlassShader.SOURCE
        val mainMarker = source.lastIndexOf("half4 main(float2")
        require(mainMarker > 0) { "reference shader has no main" }
        val head = source.substring(0, mainMarker)
        val afterMain = source.substring(mainMarker)
        val bodyStart = afterMain.indexOf('{') + 1
        val body = afterMain.substring(bodyStart, afterMain.lastIndexOf('}'))

        val arrays = StringBuilder()
        for (name in uniformNames) {
            val type = DECLARATION.findAll(head)
                .firstOrNull { it.groupValues[2] == name }
                ?.groupValues?.get(1) ?: "float"
            arrays.append("uniform $type $name[$MAX_SHAPES];\n")
        }
        arrays.append("int gShapeIndex = 0;\n")

        // Helpers above main read per-surface uniforms directly, so they index the
        // same way the body does.
        // All declarations are re-emitted as arrays below, including `content`,
        // which stays a single scene binding.
        val helpers = DECLARATION.replace(head, "")
        val rewrittenHelpers = indexUniforms(helpers)
        val rewrittenBody = indexUniforms(body, wrapInFunction = true)

        return buildString {
            append("uniform shader ").append(ReferenceParityGlassShader.CONTENT).append(";\n")
            append(arrays)
            append("uniform float2 ").append(PASS_ORIGIN).append(";\n")
            append("uniform int ").append(COUNT).append(";\n")
            append("uniform float4 ").append(RECTS).append('[').append(MAX_SHAPES).append("];\n\n")
            append(rewrittenHelpers)
            append("\nhalf4 shapeSample(float2 fragCoord, int shapeIndex) {\n")
            append("    gShapeIndex = shapeIndex;\n")
            append(rewrittenBody)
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

    private val FUNCTION = Regex("""\w+\s+\w+\s*\(([^)]*)\)\s*\{""")

    private val DECLARED = Regex("""\b(?:float|float2|float3|float4|half|half4|int|bool)\s+(\w+)\s*(?=[=;,)\\n])""")

    private fun indexUniforms(text: String, wrapInFunction: Boolean = false): String {
        // The main body arrives without its signature, so give it a synthetic one:
        // its local declarations must be seen as shadowing exactly as they are
        // inside a real function.
        val working = if (wrapInFunction) "void glassBody() {\n" + text + "\n}" else text
        // An identifier names a uniform only when nothing local shadows it.
        // Function parameters and local declarations both shadow - `layerScale`
        // and `brightness` are parameters, `layerScale` is also declared inside
        // the body. Everything not shadowed takes the shape index.
        val spans = ArrayList<IntRange>()
        var function = FUNCTION.find(working)
        while (function != null) {
            val bodyEnd = matchBrace(working, function.range.last)
            if (bodyEnd > function.range.last) {
                spans.add(function.range.first..bodyEnd)
                function = FUNCTION.find(working, bodyEnd + 1)
            } else {
                function = FUNCTION.find(working, function.range.last + 1)
            }
        }

        data class Shadow(val name: String, val start: Int, val end: Int)
        val shadows = ArrayList<Shadow>()
        var declaration = DECLARED.find(working)
        while (declaration != null) {
            val span = spans.firstOrNull { it.contains(declaration!!.range.first) }
            if (span != null) {
                // The declared name and everything after the declaration are
                // shadowed. The initialiser between them is not: `float2 layerScale =
                // max(layerScale, ...)` reads the uniform on the right-hand side.
                shadows.add(
                    Shadow(declaration.groupValues[1], declaration.range.first, declaration.range.last),
                )
                shadows.add(
                    Shadow(
                        declaration.groupValues[1],
                        declarationEnd(working, declaration.range.last),
                        span.last,
                    ),
                )
            }
            declaration = DECLARED.find(working, declaration.range.last + 1)
        }

        fun shadowed(name: String, position: Int): Boolean =
            shadows.any { it.name == name && position >= it.start && position <= it.end }

        // One pass over the original text: replacing name by name would shift the
        // offsets the shadow table was built from.
        val pattern = Regex(uniformNames.joinToString("|") { "\\b$it\\b" })
        val out = pattern.replace(working) { match ->
            if (shadowed(match.value, match.range.first)) match.value else match.value + "[gShapeIndex]"
        }
        return if (wrapInFunction) out.removePrefix("void glassBody() {\n").removeSuffix("\n}") else out
    }

    /** Index of the `;`, `,` or `)` that ends a declaration, outside nested parens. */
    private fun declarationEnd(text: String, from: Int): Int {
        var depth = 0
        var index = from
        while (index < text.length) {
            when (text[index]) {
                '(', '[' -> depth++
                ')', ']' -> if (depth == 0) return index else depth--
                ';', ',' -> if (depth == 0) return index + 1
            }
            index++
        }
        return text.length
    }

    private fun matchBrace(text: String, openIndex: Int): Int {
        var depth = 0
        var index = openIndex
        while (index < text.length) {
            when (text[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return index
                }
            }
            index++
        }
        return -1
    }
}
