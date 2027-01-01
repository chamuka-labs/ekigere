package io.github.chamukalabs.ekigere.reads

import kotlin.math.max

const val SIGLIP_SIZE = 224
private const val CHANNELS = 3
private const val PRECISION_BITS = 32 - 8 - 2
private const val RESCALE = 0.00392156862745098
private const val MEAN = 0.5f
private const val STD = 0.5f
private const val BILINEAR_SUPPORT = 1.0
private const val BYTE_MASK = 0xFF

/** Interleaved RGB bytes, row by row. Android-free so the JVM test can check it against the Python reference. */
class RgbImage(val width: Int, val height: Int, val rgb: ByteArray) {
    init { require(rgb.size == width * height * CHANNELS) }

    operator fun get(x: Int, y: Int, c: Int) = rgb[(y * width + x) * CHANNELS + c].toInt() and BYTE_MASK

    companion object {
        fun fromArgb(width: Int, height: Int, argb: IntArray): RgbImage {
            val out = ByteArray(width * height * CHANNELS)
            argb.forEachIndexed { i, p ->
                out[i * CHANNELS] = (p shr 16).toByte()
                out[i * CHANNELS + 1] = (p shr 8).toByte()
                out[i * CHANNELS + 2] = p.toByte()
            }
            return RgbImage(width, height, out)
        }
    }
}

/** Kernel bounds and fixed-point weights for one output pixel, as Pillow's precompute_coeffs makes them. */
private class Kernel(val start: Int, val weights: IntArray)

private fun bilinear(x: Double): Double {
    val a = if (x < 0) -x else x
    return if (a < 1.0) 1.0 - a else 0.0
}

private fun kernels(inSize: Int, outSize: Int): List<Kernel> {
    val scale = inSize.toDouble() / outSize
    val filterScale = max(scale, 1.0)
    val support = BILINEAR_SUPPORT * filterScale
    return (0 until outSize).map { xx ->
        val center = (xx + 0.5) * scale
        val ss = 1.0 / filterScale
        val xmin = max((center - support + 0.5).toInt(), 0)
        val xmax = minOf((center + support + 0.5).toInt(), inSize) - xmin
        val raw = DoubleArray(xmax) { x -> bilinear((x + xmin - center + 0.5) * ss) }
        val total = raw.sum()
        val weights = IntArray(xmax) { x -> fixedPoint(if (total != 0.0) raw[x] / total else raw[x]) }
        Kernel(xmin, weights)
    }
}

private fun fixedPoint(k: Double): Int {
    val scaled = k * (1 shl PRECISION_BITS)
    return if (k < 0) (-0.5 + scaled).toInt() else (0.5 + scaled).toInt()
}

private fun clip8(sum: Int): Byte {
    val v = sum shr PRECISION_BITS
    return v.coerceIn(0, BYTE_MASK).toByte()
}

private fun convolve(kernel: Kernel, sample: (Int) -> Int): Byte {
    var sum = 1 shl (PRECISION_BITS - 1)
    kernel.weights.forEachIndexed { i, w -> sum += sample(kernel.start + i) * w }
    return clip8(sum)
}

private fun horizontal(image: RgbImage, outWidth: Int): RgbImage {
    if (outWidth == image.width) return image
    val ks = kernels(image.width, outWidth)
    val out = ByteArray(outWidth * image.height * CHANNELS)
    for (y in 0 until image.height) {
        for (x in 0 until outWidth) {
            for (c in 0 until CHANNELS) out[(y * outWidth + x) * CHANNELS + c] = convolve(ks[x]) { image[it, y, c] }
        }
    }
    return RgbImage(outWidth, image.height, out)
}

private fun vertical(image: RgbImage, outHeight: Int): RgbImage {
    if (outHeight == image.height) return image
    val ks = kernels(image.height, outHeight)
    val out = ByteArray(image.width * outHeight * CHANNELS)
    for (y in 0 until outHeight) {
        for (x in 0 until image.width) {
            for (c in 0 until CHANNELS) out[(y * image.width + x) * CHANNELS + c] = convolve(ks[y]) { image[x, it, c] }
        }
    }
    return RgbImage(image.width, outHeight, out)
}

/** Pillow's 8-bit BILINEAR resize: horizontal pass, then vertical, each rounded to bytes. */
fun resizeLikePillow(image: RgbImage, outWidth: Int, outHeight: Int): RgbImage =
    vertical(horizontal(image, outWidth), outHeight)

/** The SiglipImageProcessor tensor, NCHW with N = 1, from an upright RGB image. */
fun siglipPixels(image: RgbImage): FloatArray {
    val resized = resizeLikePillow(image, SIGLIP_SIZE, SIGLIP_SIZE)
    val plane = SIGLIP_SIZE * SIGLIP_SIZE
    val out = FloatArray(CHANNELS * plane)
    for (i in 0 until plane) {
        for (c in 0 until CHANNELS) {
            val rescaled = ((resized.rgb[i * CHANNELS + c].toInt() and BYTE_MASK) * RESCALE).toFloat()
            out[c * plane + i] = (rescaled - MEAN) / STD
        }
    }
    return out
}

/** The test image formula shared with tools/models/prepare.py. */
fun syntheticImage(width: Int, height: Int): RgbImage {
    val out = ByteArray(width * height * CHANNELS)
    for (y in 0 until height) {
        for (x in 0 until width) {
            for (c in 0 until CHANNELS) out[(y * width + x) * CHANNELS + c] = ((x * 31 + y * 17 + c * 101) xor (x * y)).toByte()
        }
    }
    return RgbImage(width, height, out)
}
