package click.erikaalk.cadence.model

/**
 * WCAG 相对亮度与对比度。用来决定色块上的字该用黑还是白——
 * 设计规范要求按实测对比度定，不许一律白字。
 *
 * 输入是 0xAARRGGBB 或 0xRRGGBB 的 Int，alpha 被忽略。
 */
object ColorContrast {

    fun relativeLuminance(color: Int): Double {
        val r = channel((color shr 16) and 0xFF)
        val g = channel((color shr 8) and 0xFF)
        val b = channel(color and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun contrastRatio(a: Int, b: Int): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05) / (lo + 0.05)
    }

    /** 黑白里挑对比度高的那个，返回 0xFF000000 或 0xFFFFFFFF。 */
    fun onColorFor(background: Int): Int =
        if (contrastRatio(background, BLACK) >= contrastRatio(background, WHITE)) BLACK else WHITE

    /** 把 [color] 朝 [towards] 混合 [ratio]（0..1），用来做 hover / pressed / 淡化态。 */
    fun blend(color: Int, towards: Int, ratio: Double): Int {
        val t = ratio.coerceIn(0.0, 1.0)
        fun mix(shift: Int): Int {
            val a = (color shr shift) and 0xFF
            val b = (towards shr shift) and 0xFF
            return (a + (b - a) * t).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    const val BLACK = 0xFF000000.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()

    private fun channel(v: Int): Double {
        val s = v / 255.0
        return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
    }
}
