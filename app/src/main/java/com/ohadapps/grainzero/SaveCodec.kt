package com.ohadapps.grainzero

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Everything needed to resume a dune. Depths are the raw 600k ByteArray. */
class SaveData(
    val seed: Long,
    val dune: Int,
    val coins: Long,
    val lifetimeEarned: Long,
    val lifetimeCleared: Long,
    val playSeconds: Long,
    val selectedTool: Int,
    val unlockedTools: BooleanArray,
    val upgradeLevels: IntArray,
    val relicX: IntArray,
    val relicY: IntArray,
    val relicFound: BooleanArray,
    val initialGrains: Long,
    val depths: ByteArray,
    val won: Boolean,
)

/**
 * Binary save: magic "GZ01", header fields, then depths RLE-encoded,
 * the whole payload GZIP-compressed. Typically tens of KB.
 * Pure JVM (no Android types) so it is unit-testable.
 */
object SaveCodec {
    private const val MAGIC = 0x475A3031 // "GZ01"
    private const val VERSION = 1

    fun encode(data: SaveData): ByteArray {
        val raw = ByteArrayOutputStream()
        DataOutputStream(raw).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(VERSION)
            out.writeLong(data.seed)
            out.writeInt(data.dune)
            out.writeLong(data.coins)
            out.writeLong(data.lifetimeEarned)
            out.writeLong(data.lifetimeCleared)
            out.writeLong(data.playSeconds)
            out.writeInt(data.selectedTool)
            out.writeInt(data.unlockedTools.size)
            for (b in data.unlockedTools) out.writeBoolean(b)
            out.writeInt(data.upgradeLevels.size)
            for (v in data.upgradeLevels) out.writeInt(v)
            out.writeInt(data.relicX.size)
            for (i in data.relicX.indices) {
                out.writeInt(data.relicX[i]); out.writeInt(data.relicY[i])
                out.writeBoolean(data.relicFound.getOrElse(i) { false })
            }
            out.writeLong(data.initialGrains)
            out.writeBoolean(data.won)
            // RLE depths: (count:Short capped 65535, depth:Byte) runs.
            val rle = ByteArrayOutputStream()
            var i = 0
            while (i < data.depths.size) {
                val d = data.depths[i]
                var run = 1
                while (i + run < data.depths.size && data.depths[i + run] == d && run < 65535) run++
                rle.write((run ushr 8) and 0xFF); rle.write(run and 0xFF); rle.write(d.toInt())
                i += run
            }
            val rleBytes = rle.toByteArray()
            out.writeInt(data.depths.size)
            out.writeInt(rleBytes.size)
            out.write(rleBytes)
        }
        val gz = ByteArrayOutputStream()
        GZIPOutputStream(gz).use { it.write(raw.toByteArray()) }
        return gz.toByteArray()
    }

    /** Returns null on any corruption — caller starts a fresh dune, never crashes. */
    fun decode(bytes: ByteArray, expectedCells: Int): SaveData? = try {
        val raw = GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
        DataInputStream(ByteArrayInputStream(raw)).use { inp ->
            if (inp.readInt() != MAGIC) return null
            if (inp.readInt() != VERSION) return null
            val seed = inp.readLong()
            val dune = inp.readInt()
            val coins = inp.readLong()
            val lifetimeEarned = inp.readLong()
            val lifetimeCleared = inp.readLong()
            val playSeconds = inp.readLong()
            val selectedTool = inp.readInt()
            val nTools = inp.readInt()
            if (nTools !in 1..64) return null
            val unlocked = BooleanArray(nTools) { inp.readBoolean() }
            val nUp = inp.readInt()
            if (nUp !in 1..64) return null
            val levels = IntArray(nUp) { inp.readInt() }
            val nRelics = inp.readInt()
            if (nRelics !in 0..256) return null
            val rx = IntArray(nRelics); val ry = IntArray(nRelics); val rf = BooleanArray(nRelics)
            for (i in 0 until nRelics) { rx[i] = inp.readInt(); ry[i] = inp.readInt(); rf[i] = inp.readBoolean() }
            val initial = inp.readLong()
            val won = inp.readBoolean()
            val cells = inp.readInt()
            if (cells != expectedCells) return null
            val rleLen = inp.readInt()
            if (rleLen < 0 || rleLen > cells * 3) return null
            val rle = ByteArray(rleLen); inp.readFully(rle)
            val depths = ByteArray(cells)
            var pos = 0; var j = 0
            while (j + 2 < rle.size) {
                val run = ((rle[j].toInt() and 0xFF) shl 8) or (rle[j + 1].toInt() and 0xFF)
                val d = rle[j + 2]
                if (d < 0 || d > 3 || pos + run > cells) return null
                depths.fill(d, pos, pos + run)
                pos += run; j += 3
            }
            if (pos != cells) return null
            SaveData(seed, dune, coins, lifetimeEarned, lifetimeCleared, playSeconds,
                selectedTool, unlocked, levels, rx, ry, rf, initial, depths, won)
        }
    } catch (e: Exception) {
        null
    }
}
