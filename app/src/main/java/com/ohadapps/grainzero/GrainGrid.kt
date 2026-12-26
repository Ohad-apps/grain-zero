package com.ohadapps.grainzero

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

enum class BrushShape { CIRCLE, ELLIPSE, SQUARE, BAND, RING }

/**
 * The whole field: one flat ByteArray of depths (0..3) + one flat IntArray of
 * ARGB pixels. No object per grain, no allocation inside the brush loop.
 * 1000x600 = 600,000 cells; generation targets an exact grain total.
 */
class GrainGrid(val width: Int = 1000, val height: Int = 600) {
    val depths = ByteArray(width * height)
    val pixels = IntArray(width * height)
    var remainingGrains: Long = 0L
        private set
    var initialGrains: Long = 0L
        private set

    // Dirty rectangle (inclusive), for Bitmap.setPixels of only what changed.
    var dirtyMinX = width; var dirtyMinY = height; var dirtyMaxX = -1; var dirtyMaxY = -1
    val hasDirty: Boolean get() = dirtyMaxX >= dirtyMinX && dirtyMaxY >= dirtyMinY
    fun clearDirty() { dirtyMinX = width; dirtyMinY = height; dirtyMaxX = -1; dirtyMaxY = -1 }

    private var brushCounter = 0

    fun depthAt(x: Int, y: Int): Int =
        if (x in 0 until width && y in 0 until height) depths[y * width + x].toInt() else 0

    /**
     * Generate dunes from value noise and adjust to exactly [targetGrains].
     * [keepDeep] cells (relic spots) are forced to depth >= 2 before adjustment
     * and are never lowered by it.
     */
    fun generate(seed: Long, targetGrains: Long, keepDeep: IntArray = IntArray(0)) {
        val rnd = Random(seed)
        // Value-noise lattice, bilinearly interpolated, two octaves.
        val cell = 90
        val lw = width / cell + 3
        val lh = height / cell + 3
        val lattice = FloatArray(lw * lh) { rnd.nextFloat() }
        val cell2 = 31
        val lw2 = width / cell2 + 3
        val lh2 = height / cell2 + 3
        val lattice2 = FloatArray(lw2 * lh2) { rnd.nextFloat() }

        fun noise(lat: FloatArray, lw_: Int, c: Int, x: Int, y: Int): Float {
            val gx = x.toFloat() / c; val gy = y.toFloat() / c
            val x0 = floor(gx).toInt(); val y0 = floor(gy).toInt()
            val fx = gx - x0; val fy = gy - y0
            val sx = fx * fx * (3 - 2 * fx); val sy = fy * fy * (3 - 2 * fy)
            val i = y0 * lw_ + x0
            val a = lat[i]; val b = lat[i + 1]; val cc = lat[i + lw_]; val d = lat[i + lw_ + 1]
            return (a + (b - a) * sx) + ((cc + (d - cc) * sx) - (a + (b - a) * sx)) * sy
        }

        var total = 0L
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val n = noise(lattice, lw, cell, x, y) * 0.72f +
                    noise(lattice2, lw2, cell2, x, y) * 0.28f
                // Slight per-cell grain variation so dunes are not glassy.
                val v = n + (hash01(x, y, seed) - 0.5f) * 0.14f
                val d = when {
                    v < 0.30f -> 0
                    v < 0.52f -> 1
                    v < 0.72f -> 2
                    else -> 3
                }
                depths[row + x] = d.toByte()
                total += d
            }
        }
        val protectedCell = BooleanArray(width * height)
        for (idx in keepDeep) {
            if (idx in depths.indices) {
                protectedCell[idx] = true
                if (depths[idx] < 2) { total += 2 - depths[idx]; depths[idx] = 2 }
            }
        }
        // Adjust to the exact target by nudging random cells up/down.
        var guard = 0
        while (total != targetGrains && guard < 4_000_000) {
            guard++
            val idx = rnd.nextInt(depths.size)
            if (total < targetGrains && depths[idx] < 3) { depths[idx]++; total++ }
            else if (total > targetGrains && depths[idx] > 0 && !protectedCell[idx]) { depths[idx]--; total-- }
        }
        remainingGrains = total
        initialGrains = total
        repaintAll()
    }

    /** Load depths from a save; recomputes totals and pixels. */
    fun loadDepths(saved: ByteArray, initial: Long) {
        require(saved.size == depths.size) { "depth size mismatch" }
        saved.copyInto(depths)
        var total = 0L
        for (d in depths) total += d
        remainingGrains = total
        initialGrains = if (initial > 0) initial else total
        repaintAll()
    }

    fun repaintAll() {
        for (i in depths.indices) pixels[i] = PALETTE[depths[i].toInt()]
        dirtyMinX = 0; dirtyMinY = 0; dirtyMaxX = width - 1; dirtyMaxY = height - 1
    }

    /**
     * Apply a brush. [power] is fractional: the integer part always removes,
     * the fraction removes one extra layer with that probability per cell
     * (deterministic hash of cell + stroke counter — no Random, no allocation).
     * Returns grains collected (== coins earned).
     */
    fun applyBrush(cx: Int, cy: Int, radius: Int, power: Float, shape: BrushShape): Long {
        if (radius <= 0 || power <= 0f || remainingGrains == 0L) return 0L
        brushCounter++
        val baseRemove = floor(power).toInt()
        val frac = power - baseRemove
        val fracThreshold = (frac * 1000).toInt()

        // Shape extents: rx/ry are half-extents of the bounding box.
        val rx: Int; val ry: Int
        when (shape) {
            BrushShape.ELLIPSE -> { rx = radius; ry = max(3, radius * 55 / 100) }
            BrushShape.BAND -> { rx = radius; ry = max(3, radius * 28 / 100) }
            else -> { rx = radius; ry = radius }
        }
        val minX = max(0, cx - rx); val maxX = min(width - 1, cx + rx)
        val minY = max(0, cy - ry); val maxY = min(height - 1, cy + ry)
        if (minX > maxX || minY > maxY) return 0L

        val r2 = radius.toLong() * radius
        val ringInner = max(0, radius - max(4, radius * 30 / 100))
        val ringInner2 = ringInner.toLong() * ringInner
        var collected = 0L

        for (y in minY..maxY) {
            val dy = y - cy
            val row = y * width
            for (x in minX..maxX) {
                val dx = x - cx
                val inside = when (shape) {
                    BrushShape.CIRCLE -> dx.toLong() * dx + dy.toLong() * dy <= r2
                    BrushShape.RING -> {
                        val d2 = dx.toLong() * dx + dy.toLong() * dy
                        d2 <= r2 && d2 >= ringInner2
                    }
                    BrushShape.ELLIPSE -> {
                        val nx = dx.toFloat() / rx; val ny = dy.toFloat() / ry
                        nx * nx + ny * ny <= 1f
                    }
                    BrushShape.SQUARE, BrushShape.BAND -> true // bounding box is the shape
                }
                if (!inside) continue
                val idx = row + x
                val d = depths[idx].toInt()
                if (d == 0) continue
                var remove = baseRemove
                if (fracThreshold > 0 && hash1000(idx, brushCounter) < fracThreshold) remove++
                if (remove <= 0) continue
                if (remove > d) remove = d
                val nd = d - remove
                depths[idx] = nd.toByte()
                pixels[idx] = PALETTE[nd]
                collected += remove
            }
        }
        if (collected > 0) {
            remainingGrains -= collected
            if (minX < dirtyMinX) dirtyMinX = minX
            if (minY < dirtyMinY) dirtyMinY = minY
            if (maxX > dirtyMaxX) dirtyMaxX = maxX
            if (maxY > dirtyMaxY) dirtyMaxY = maxY
        }
        return collected
    }

    /** Grains in a block (for radar clusters / bot targeting). Sampled if large. */
    fun blockGrains(bx: Int, by: Int, block: Int): Long {
        var sum = 0L
        val x1 = min(width, bx + block); val y1 = min(height, by + block)
        for (y in by until y1) {
            val row = y * width
            for (x in bx until x1) sum += depths[row + x]
        }
        return sum
    }

    /** Densest blocks of [block] size, descending. Returns (centerX, centerY, grains). */
    fun densestBlocks(block: Int, limit: Int): List<Triple<Int, Int, Long>> {
        val out = ArrayList<Triple<Int, Int, Long>>()
        var by = 0
        while (by < height) {
            var bx = 0
            while (bx < width) {
                val g = blockGrains(bx, by, block)
                if (g > 0) out.add(Triple(bx + block / 2, by + block / 2, g))
                bx += block
            }
            by += block
        }
        out.sortByDescending { it.third }
        return if (out.size > limit) out.subList(0, limit) else out
    }

    companion object {
        // Basalt, thin sand, dune, deep crest.
        val PALETTE = intArrayOf(
            0xFF2D2A26.toInt(),
            0xFFE6C28B.toInt(),
            0xFFD4A359.toInt(),
            0xFFB87F33.toInt(),
        )

        fun hash01(x: Int, y: Int, seed: Long): Float {
            var h = (x * 374761393 + y * 668265263 + (seed xor (seed ushr 32)).toInt() * 974634211)
            h = (h xor (h ushr 13)) * 1274126177
            h = h xor (h ushr 16)
            return (h and 0xFFFF) / 65535f
        }

        fun hash1000(idx: Int, counter: Int): Int {
            var h = idx * 2654435761u.toInt() xor (counter * 40503)
            h = (h xor (h ushr 13)) * 1274126177
            h = h xor (h ushr 16)
            return abs(h % 1000)
        }

        /** Distance helper for stroke interpolation steps. */
        fun dist(x0: Float, y0: Float, x1: Float, y1: Float): Float {
            val dx = x1 - x0; val dy = y1 - y0
            return sqrt(dx * dx + dy * dy)
        }
    }
}
