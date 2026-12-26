package com.ohadapps.grainzero

import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

class Bot(var x: Float, var y: Float) {
    var tx: Float = x; var ty: Float = y
    var brushTimer: Float = 0f
    var retargetTimer: Float = 0f
    var heading: Float = 0f
}

class Relic(val defIndex: Int, val x: Int, val y: Int, var found: Boolean = false) {
    val def: RelicDef get() = Economy.RELICS[defIndex]
}

class Toast(val text: String, val atMs: Long)

/**
 * Mutable game state + rules. UI reads it every frame; all economy/board
 * mutations go through here so coins can never desync from grains.
 */
class GameState {
    val grid = GrainGrid()
    var seed: Long = 1L; private set
    var dune: Int = 1; private set
    var coins: Long = 0L; private set
    var lifetimeEarned: Long = 0L; private set
    var lifetimeCleared: Long = 0L; private set
    var playSeconds: Float = 0f; private set
    var selectedTool: Int = 0
    val unlockedTools = BooleanArray(Economy.TOOLS.size)
    val upgradeLevels = IntArray(Economy.UPGRADES.size)
    val relics = ArrayList<Relic>()
    val bots = ArrayList<Bot>()
    var won: Boolean = false; private set
    var toast: Toast? = null; private set
    var lastRelicAt: Pair<Int, Int>? = null; private set
    var lastRelicAtMs: Long = 0L; private set

    // Radar cluster cache, refreshed ~1/s while radar is active.
    var radarClusters: List<Triple<Int, Int, Long>> = emptyList(); private set
    private var radarTimer = 0f
    private val rnd = Random(System.nanoTime())

    val tool: ToolDef get() = Economy.TOOLS[selectedTool]
    fun level(id: String): Int = upgradeLevels[Economy.UPGRADES.indexOfFirst { it.id == id }]
    val remainingFraction: Double
        get() = if (grid.initialGrains == 0L) 0.0
        else grid.remainingGrains.toDouble() / grid.initialGrains.toDouble()
    val clearedFraction: Double get() = 1.0 - remainingFraction
    val finalCleanup: Boolean get() = !won && remainingFraction in 0.0000001..0.01
    val radarActive: Boolean
        get() = !won && grid.remainingGrains > 0 &&
            remainingFraction <= Economy.radarThresholdFraction(level("radar"))

    fun newDune(newSeed: Long, duneNumber: Int, keepLifetime: Boolean) {
        seed = newSeed; dune = duneNumber
        coins = 0; won = false; selectedTool = 0
        if (!keepLifetime) { lifetimeEarned = 0; lifetimeCleared = 0; playSeconds = 0f }
        unlockedTools.fill(false); unlockedTools[0] = true
        upgradeLevels.fill(0)
        bots.clear()
        placeRelics(newSeed)
        grid.generate(newSeed, Economy.grainsForDune(duneNumber),
            relics.map { it.y * grid.width + it.x }.toIntArray())
        radarClusters = emptyList()
        toast = Toast("Dune $duneNumber — ${fmt(grid.initialGrains)} grains. Reach zero.", now())
    }

    private fun placeRelics(s: Long) {
        relics.clear()
        val r = Random(s xor 0x5DEECE66DL)
        // Spread relics over a jittered 6x4 sector grid so none cluster.
        val order = Economy.RELICS.indices.shuffled(r)
        var k = 0
        for (row in 0 until 4) for (col in 0 until 6) {
            if (k >= order.size) break
            val x = (col * grid.width / 6 + 40 + r.nextInt(grid.width / 6 - 80)).coerceIn(5, grid.width - 6)
            val y = (row * grid.height / 4 + 35 + r.nextInt(grid.height / 4 - 70)).coerceIn(5, grid.height - 6)
            relics.add(Relic(order[k++], x, y))
        }
    }

    /** Player brush at board coords. [pressureScale] 0.6..1.4 for stylus, 1 for finger. */
    fun playerBrush(cx: Int, cy: Int, pressureScale: Float): Long {
        if (won) return 0
        val radius = (Economy.effectiveRadius(tool, level("radius"), finalCleanup) * pressureScale)
            .toInt().coerceAtLeast(2)
        val power = Economy.effectivePower(tool, level("power"))
        val got = grid.applyBrush(cx, cy, radius, power, tool.shape)
        if (got > 0) earn(got)
        return got
    }

    fun currentRadius(pressureScale: Float): Int =
        (Economy.effectiveRadius(tool, level("radius"), finalCleanup) * pressureScale)
            .toInt().coerceAtLeast(2)

    private fun earn(grains: Long) {
        coins += grains
        lifetimeEarned += grains
        lifetimeCleared += grains
        checkRelics()
        if (grid.remainingGrains == 0L && !won) {
            won = true
            toast = Toast("ZERO. The dune is gone.", now())
        }
    }

    private fun checkRelics() {
        for (relic in relics) {
            if (!relic.found && grid.depthAt(relic.x, relic.y) == 0) {
                relic.found = true
                val payout = Economy.relicPayout(relic.def.value, level("magnet"))
                coins += payout
                lifetimeEarned += payout
                lastRelicAt = relic.x to relic.y
                lastRelicAtMs = now()
                toast = Toast("${relic.def.name} unearthed  +${fmt(payout)} coins", now())
            }
        }
    }

    fun buyTool(index: Int): Boolean {
        if (index !in Economy.TOOLS.indices || unlockedTools[index]) return false
        val cost = Economy.TOOLS[index].unlockCost
        if (coins < cost) return false
        coins -= cost
        unlockedTools[index] = true
        selectedTool = index
        toast = Toast("${Economy.TOOLS[index].name} unlocked", now())
        return true
    }

    fun buyUpgrade(index: Int): Boolean {
        if (index !in Economy.UPGRADES.indices) return false
        val def = Economy.UPGRADES[index]
        val lvl = upgradeLevels[index]
        if (lvl >= def.maxLevel) return false
        val cost = Economy.cost(def, lvl)
        if (coins < cost) return false
        coins -= cost
        upgradeLevels[index] = lvl + 1
        if (def.id == "bot") spawnBot()
        toast = Toast("${def.name} → level ${lvl + 1}", now())
        return true
    }

    private fun spawnBot() {
        val x = 80f + rnd.nextFloat() * (grid.width - 160)
        val y = 80f + rnd.nextFloat() * (grid.height - 160)
        bots.add(Bot(x, y).also { pickTarget(it) })
    }

    private fun syncBots() {
        val want = level("bot")
        while (bots.size < want) spawnBot()
        while (bots.size > want) bots.removeAt(bots.lastIndex)
    }

    private fun pickTarget(bot: Bot) {
        if (grid.remainingGrains == 0L) return
        if (remainingFraction <= 0.02) {
            // Endgame: hunt the densest remaining cluster directly.
            val clusters = if (radarClusters.isNotEmpty()) radarClusters
                else grid.densestBlocks(40, 8)
            if (clusters.isNotEmpty()) {
                val c = clusters[rnd.nextInt(min(3, clusters.size))]
                bot.tx = c.first.toFloat(); bot.ty = c.second.toFloat()
                return
            }
        }
        // Sample candidate spots, go where the sand is deepest.
        var bestScore = -1L; var bx = bot.x; var by = bot.y
        repeat(24) {
            val x = 30 + rnd.nextInt(grid.width - 60)
            val y = 30 + rnd.nextInt(grid.height - 60)
            val score = grid.blockGrains(max(0, x - 15), max(0, y - 15), 30)
            if (score > bestScore) { bestScore = score; bx = x.toFloat(); by = y.toFloat() }
        }
        bot.tx = bx; bot.ty = by
    }

    /** Advance bots, radar cache and clock. [dt] seconds, clamped by caller. */
    fun tick(dt: Float) {
        if (!won) playSeconds += dt
        syncBots()
        if (radarActive) {
            radarTimer -= dt
            if (radarTimer <= 0f) {
                radarTimer = 1f
                radarClusters = grid.densestBlocks(40, 10)
            }
        } else if (radarClusters.isNotEmpty() && !finalCleanup) {
            radarClusters = emptyList()
        }
        if (won || bots.isEmpty()) return
        val speed = Economy.botSpeedCellsPerSec(level("magnet"))
        for (bot in bots) {
            val dx = bot.tx - bot.x; val dy = bot.ty - bot.y
            val dist = sqrt(dx * dx + dy * dy)
            bot.retargetTimer -= dt
            if (dist < 12f || bot.retargetTimer <= 0f) {
                pickTarget(bot)
                bot.retargetTimer = 4f + rnd.nextFloat() * 2f
            } else {
                bot.heading = kotlin.math.atan2(dy, dx)
                val step = min(dist, speed * dt)
                bot.x += dx / dist * step
                bot.y += dy / dist * step
            }
            bot.brushTimer -= dt
            if (bot.brushTimer <= 0f) {
                bot.brushTimer = 0.18f
                val got = grid.applyBrush(bot.x.toInt(), bot.y.toInt(), 8, 1f, BrushShape.CIRCLE)
                if (got > 0) earn(got)
            }
        }
    }

    // ---- persistence ----
    fun toSave(): SaveData = SaveData(
        seed, dune, coins, lifetimeEarned, lifetimeCleared, playSeconds.toLong(),
        selectedTool, unlockedTools.copyOf(), upgradeLevels.copyOf(),
        relics.map { it.x }.toIntArray(), relics.map { it.y }.toIntArray(),
        relics.map { it.found }.toBooleanArray(),
        grid.initialGrains, grid.depths.copyOf(), won,
    )

    fun loadFrom(data: SaveData) {
        seed = data.seed; dune = data.dune; coins = data.coins
        lifetimeEarned = data.lifetimeEarned; lifetimeCleared = data.lifetimeCleared
        playSeconds = data.playSeconds.toFloat()
        selectedTool = data.selectedTool.coerceIn(0, Economy.TOOLS.lastIndex)
        unlockedTools.fill(false)
        for (i in unlockedTools.indices) unlockedTools[i] = data.unlockedTools.getOrElse(i) { i == 0 }
        if (!unlockedTools[selectedTool]) selectedTool = 0
        upgradeLevels.fill(0)
        for (i in upgradeLevels.indices) {
            upgradeLevels[i] = data.upgradeLevels.getOrElse(i) { 0 }
                .coerceIn(0, Economy.UPGRADES[i].maxLevel)
        }
        relics.clear()
        // Relic identities are re-derived from the seed; positions/found from save.
        placeRelics(seed)
        for (i in relics.indices) {
            if (i < data.relicX.size) {
                relics[i] = Relic(relics[i].defIndex, data.relicX[i], data.relicY[i],
                    data.relicFound.getOrElse(i) { false })
            }
        }
        grid.loadDepths(data.depths, data.initialGrains)
        won = data.won || grid.remainingGrains == 0L
        bots.clear(); syncBots()
        radarClusters = emptyList()
    }

    fun saveTo(file: File) {
        try {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeBytes(SaveCodec.encode(toSave()))
            if (!tmp.renameTo(file)) { file.writeBytes(tmp.readBytes()); tmp.delete() }
        } catch (_: Exception) { /* autosave failure must never crash play */ }
    }

    fun loadFromFile(file: File): Boolean {
        if (!file.exists()) return false
        val data = try { SaveCodec.decode(file.readBytes(), grid.width * grid.height) }
            catch (_: Exception) { null } ?: return false
        loadFrom(data)
        return true
    }

    // ---- demo scenes for emulator screenshots (intent extras only) ----
    fun demoScene(kind: String) {
        newDune(20261226L, 1, keepLifetime = false)
        when (kind) {
            "radar" -> {
                // Clear ~99.4% leaving a few clusters, radar + bots hunting.
                coins = 48_200
                upgradeLevels[2] = 3; upgradeLevels[3] = 2; upgradeLevels[0] = 6; upgradeLevels[1] = 4
                unlockedTools[1] = true; unlockedTools[2] = true; unlockedTools[3] = true
                selectedTool = 3
                // Deterministic sweep leaving two sand islands for the radar.
                var ty = 30
                while (ty < grid.height) {
                    var tx = 30
                    while (tx < grid.width) {
                        val nearA = (tx - 820) * (tx - 820) + (ty - 430) * (ty - 430) < 65 * 65
                        val nearB = (tx - 180) * (tx - 180) + (ty - 120) * (ty - 120) < 65 * 65
                        if (!nearA && !nearB) grid.applyBrush(tx, ty, 38, 3f, BrushShape.SQUARE)
                        tx += 60
                    }
                    ty += 60
                }
                // Trim island edges so the demo sits in Final Cleanup (<1%).
                for ((cx, cy) in listOf(820 to 430, 180 to 120)) {
                    for ((ox, oy) in listOf(52 to 0, -52 to 0, 0 to 52, 0 to -52,
                        37 to 37, 37 to -37, -37 to 37, -37 to -37)) {
                        grid.applyBrush(cx + ox, cy + oy, 30, 3f, BrushShape.CIRCLE)
                    }
                }
                syncBots(); radarClusters = grid.densestBlocks(40, 10)
                toast = Toast("Radar: last grains located", now())
            }
            "victory" -> {
                var ty = 50
                while (ty < grid.height + 50) {
                    var tx = 50
                    while (tx < grid.width + 50) {
                        grid.applyBrush(tx, ty, 56, 3f, BrushShape.SQUARE)
                        tx += 100
                    }
                    ty += 100
                }
                coins = 132_450; lifetimeEarned = 1_090_000; lifetimeCleared = 1_000_000
                playSeconds = 2_145f
                relics.forEach { it.found = true }
                won = true
            }
            else -> { // "play": mid-game, a swept clearing, bots, shop affordable
                coins = 26_840
                upgradeLevels[0] = 4; upgradeLevels[1] = 3; upgradeLevels[2] = 2; upgradeLevels[4] = 2
                unlockedTools[1] = true; unlockedTools[2] = true; selectedTool = 2
                // Sweep a broad S-curve clearing so layers/relic ground show.
                var x = 60f
                while (x < 760f) {
                    val y = 300f + 150f * kotlin.math.sin(x / 140f)
                    grid.applyBrush(x.toInt(), y.toInt(), 55, 2f, BrushShape.CIRCLE)
                    x += 18f
                }
                grid.applyBrush(300, 300, 90, 3f, BrushShape.CIRCLE)
                lifetimeCleared = grid.initialGrains - grid.remainingGrains
                lifetimeEarned = lifetimeCleared + 9_000
                syncBots()
                toast = Toast("Amber Fossil unearthed  +4,000 coins", now())
            }
        }
    }

    private fun now(): Long = System.currentTimeMillis()

    companion object {
        fun fmt(n: Long): String = "%,d".format(n)
        fun fmtTime(seconds: Float): String {
            val s = seconds.toInt()
            return "%d:%02d".format(s / 60, s % 60)
        }
    }
}
