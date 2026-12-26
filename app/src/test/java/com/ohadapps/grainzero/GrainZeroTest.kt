package com.ohadapps.grainzero

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GrainGridTest {
    @Test fun generationHitsExactMillion() {
        val grid = GrainGrid()
        grid.generate(42L, 1_000_000L)
        assertEquals(1_000_000L, grid.remainingGrains)
        assertEquals(1_000_000L, grid.initialGrains)
        var sum = 0L
        for (d in grid.depths) { assertTrue(d in 0..3); sum += d }
        assertEquals(1_000_000L, sum)
    }

    @Test fun generationIsDeterministicPerSeed() {
        val a = GrainGrid(); a.generate(7L, 1_000_000L)
        val b = GrainGrid(); b.generate(7L, 1_000_000L)
        assertTrue(a.depths.contentEquals(b.depths))
        val c = GrainGrid(); c.generate(8L, 1_000_000L)
        assertTrue(!a.depths.contentEquals(c.depths))
    }

    @Test fun relicCellsStayDeep() {
        val grid = GrainGrid()
        val spots = intArrayOf(100 * 1000 + 100, 300 * 1000 + 500, 599 * 1000 + 999)
        grid.generate(99L, 1_000_000L, spots)
        for (s in spots) assertTrue(grid.depths[s] >= 2)
        assertEquals(1_000_000L, grid.remainingGrains)
    }

    @Test fun brushCollectsExactlyWhatItRemoves() {
        val grid = GrainGrid(); grid.generate(3L, 1_000_000L)
        val before = grid.remainingGrains
        val got = grid.applyBrush(500, 300, 40, 2f, BrushShape.CIRCLE)
        assertTrue(got > 0)
        assertEquals(before - got, grid.remainingGrains)
        // Second identical pass removes less (layers already stripped).
        val got2 = grid.applyBrush(500, 300, 40, 2f, BrushShape.CIRCLE)
        assertTrue(got2 < got)
        // Pixel buffer matches depths after brushing.
        for (i in grid.depths.indices step 977) {
            assertEquals(GrainGrid.PALETTE[grid.depths[i].toInt()], grid.pixels[i])
        }
    }

    @Test fun brushAtEdgesAndShapesDoNotCrash() {
        val grid = GrainGrid(); grid.generate(5L, 1_000_000L)
        for (shape in BrushShape.entries) {
            grid.applyBrush(0, 0, 50, 3f, shape)
            grid.applyBrush(999, 599, 50, 3f, shape)
            grid.applyBrush(-20, -20, 50, 3f, shape)
            grid.applyBrush(500, 300, 0, 3f, shape)
        }
        assertTrue(grid.remainingGrains in 0 until 1_000_000L)
    }

    @Test fun fractionalPowerRemovesBetweenFloorAndCeil() {
        val grid = GrainGrid(); grid.generate(11L, 1_000_000L)
        // Power 0.5 over a big area: roughly half the surface cells lose a layer.
        val got = grid.applyBrush(500, 300, 120, 0.5f, BrushShape.CIRCLE)
        assertTrue("got=$got", got in 5_000..40_000)
    }

    @Test fun clearingEverythingReachesZero() {
        val grid = GrainGrid(100, 60)
        grid.generate(1L, 10_000L)
        var guard = 0
        while (grid.remainingGrains > 0 && guard++ < 200) {
            grid.applyBrush(50, 30, 80, 3f, BrushShape.SQUARE)
        }
        assertEquals(0L, grid.remainingGrains)
    }

    @Test fun densestBlocksFindsSand() {
        val grid = GrainGrid(); grid.generate(13L, 1_000_000L)
        val blocks = grid.densestBlocks(40, 5)
        assertEquals(5, blocks.size)
        assertTrue(blocks.first().third >= blocks.last().third)
        assertTrue(blocks.first().third > 0)
    }
}

class EconomyTest {
    @Test fun costFormula() {
        val radius = Economy.UPGRADES.first { it.id == "radius" }
        assertEquals(150L, Economy.cost(radius, 0))
        assertEquals(232L, Economy.cost(radius, 1)) // floor(150*1.55)
        assertEquals(Long.MAX_VALUE, Economy.cost(radius, radius.maxLevel))
        for (def in Economy.UPGRADES) {
            var prev = 0L
            for (lvl in 0 until def.maxLevel) {
                val c = Economy.cost(def, lvl)
                assertTrue(c > prev); prev = c
            }
        }
    }

    @Test fun everythingIsAffordableWithinLifetimeIncome() {
        val sink = Economy.totalToolCost() + Economy.totalUpgradeCost()
        val income = Economy.BOARD_GRAINS + Economy.totalRelicValue()
        assertTrue("sink=$sink income=$income", sink < income)
        // And not trivially cheap: choices must matter mid-game.
        assertTrue(sink > income * 0.6)
    }

    @Test fun sevenToolsFiveUpgrades() {
        assertEquals(7, Economy.TOOLS.size)
        assertEquals(5, Economy.UPGRADES.size)
        assertEquals(0L, Economy.TOOLS.first().unlockCost)
        // Each tool affordable well before the field is gone.
        for (tool in Economy.TOOLS) assertTrue(tool.unlockCost < Economy.BOARD_GRAINS / 2)
    }

    @Test fun relicsTotalAboutNinetyThousand() {
        assertEquals(24, Economy.RELICS.size)
        assertTrue(Economy.totalRelicValue() in 110_000..130_000)
        assertEquals(1_800L, Economy.relicPayout(1_500, 1)) // +20% magnet
    }

    @Test fun radiusAndPowerScaling() {
        val pebble = Economy.TOOLS.first()
        assertEquals(7, Economy.effectiveRadius(pebble, 0, false))
        assertTrue(Economy.effectiveRadius(pebble, 15, false) > 25)
        assertTrue(Economy.effectiveRadius(pebble, 0, true) > 7) // final cleanup
        assertEquals(1f, Economy.effectivePower(pebble, 0))
        assertEquals(4f, Economy.effectivePower(pebble, 12))
    }

    @Test fun radarWakesBeforeLastPercent() {
        assertTrue(Economy.radarThresholdFraction(0) >= 0.02)
        assertTrue(Economy.radarThresholdFraction(5) > Economy.radarThresholdFraction(0))
        assertTrue(Economy.radarPingSeconds(5) < Economy.radarPingSeconds(0))
    }

    @Test fun duneScaling() {
        assertEquals(1_000_000L, Economy.grainsForDune(1))
        assertEquals(1_050_000L, Economy.grainsForDune(2))
        assertEquals(1_500_000L, Economy.grainsForDune(99)) // capped
    }
}

class SaveCodecTest {
    private fun sampleData(): SaveData {
        val grid = GrainGrid(); grid.generate(21L, 1_000_000L)
        grid.applyBrush(200, 200, 60, 2f, BrushShape.CIRCLE)
        return SaveData(
            seed = 21L, dune = 2, coins = 12_345, lifetimeEarned = 50_000,
            lifetimeCleared = 48_000, playSeconds = 900, selectedTool = 2,
            unlockedTools = booleanArrayOf(true, true, true, false, false, false, false),
            upgradeLevels = intArrayOf(3, 2, 1, 0, 4),
            relicX = intArrayOf(10, 500), relicY = intArrayOf(20, 300),
            relicFound = booleanArrayOf(true, false),
            initialGrains = 1_000_000L, depths = grid.depths.copyOf(), won = false,
        )
    }

    @Test fun roundTripPreservesEverything() {
        val data = sampleData()
        val decoded = SaveCodec.decode(SaveCodec.encode(data), 1000 * 600)
        assertNotNull(decoded); decoded!!
        assertEquals(data.seed, decoded.seed)
        assertEquals(data.dune, decoded.dune)
        assertEquals(data.coins, decoded.coins)
        assertEquals(data.selectedTool, decoded.selectedTool)
        assertTrue(data.unlockedTools.contentEquals(decoded.unlockedTools))
        assertTrue(data.upgradeLevels.contentEquals(decoded.upgradeLevels))
        assertTrue(data.relicFound.contentEquals(decoded.relicFound))
        assertTrue(data.depths.contentEquals(decoded.depths))
    }

    @Test fun saveIsSmall() {
        val bytes = SaveCodec.encode(sampleData())
        assertTrue("save=${bytes.size} bytes", bytes.size < 250_000)
    }

    @Test fun corruptSaveDecodesToNull() {
        assertNull(SaveCodec.decode(byteArrayOf(1, 2, 3), 600_000))
        val good = SaveCodec.encode(sampleData())
        val broken = good.copyOf(); broken[broken.size / 2] = 0
        // Either null or still-valid; must never throw.
        SaveCodec.decode(broken, 600_000)
        assertNull(SaveCodec.decode(good, 12345)) // wrong board size
    }
}

class GameStateTest {
    @Test fun newDuneStartsAtMillionWithFirstTool() {
        val g = GameState(); g.newDune(123L, 1, keepLifetime = false)
        assertEquals(1_000_000L, g.grid.remainingGrains)
        assertEquals(0L, g.coins)
        assertTrue(g.unlockedTools[0])
        assertEquals(24, g.relics.size)
        for (r in g.relics) assertTrue(g.grid.depthAt(r.x, r.y) >= 2)
    }

    @Test fun brushingEarnsOneCoinPerGrain() {
        val g = GameState(); g.newDune(123L, 1, keepLifetime = false)
        val got = g.playerBrush(500, 300, 1f)
        assertTrue(got > 0)
        assertEquals(got, g.coins)
        assertEquals(1_000_000L - got, g.grid.remainingGrains)
    }

    @Test fun buyingChecksBalance() {
        val g = GameState(); g.newDune(123L, 1, keepLifetime = false)
        assertTrue(!g.buyTool(1)) // 500 coins, have 0
        assertTrue(!g.buyUpgrade(2)) // bot 1000
        // Earn by clearing a lot with direct grid access through player brush loops.
        var guard = 0
        while (g.coins < 2_000 && guard++ < 500) {
            g.playerBrush(100 + (guard * 37) % 800, 100 + (guard * 53) % 400, 1.4f)
        }
        assertTrue(g.coins >= 2_000)
        val before = g.coins
        assertTrue(g.buyTool(1))
        assertEquals(before - 500, g.coins)
        assertTrue(g.unlockedTools[1])
        assertTrue(g.buyUpgrade(2)) // first bot
        assertEquals(1, g.level("bot"))
        g.tick(0.016f)
        assertEquals(1, g.bots.size)
    }

    @Test fun botsClearSandAndEarn() {
        val g = GameState(); g.newDune(77L, 1, keepLifetime = false)
        var guard = 0
        while (g.coins < 1_000 && guard++ < 500) {
            g.playerBrush(100 + (guard * 41) % 800, 100 + (guard * 59) % 400, 1.4f)
        }
        assertTrue(g.buyUpgrade(2))
        val remainingBefore = g.grid.remainingGrains
        repeat(600) { g.tick(1f / 60f) } // 10 seconds of bot work
        assertTrue(g.grid.remainingGrains < remainingBefore)
    }

    @Test fun saveLoadRoundTripThroughGameState() {
        val g = GameState(); g.newDune(55L, 3, keepLifetime = false)
        repeat(30) { g.playerBrush(200 + it * 10, 250, 1.2f) }
        val restored = GameState()
        restored.loadFrom(g.toSave())
        assertEquals(g.coins, restored.coins)
        assertEquals(g.dune, restored.dune)
        assertEquals(g.grid.remainingGrains, restored.grid.remainingGrains)
        assertTrue(g.grid.depths.contentEquals(restored.grid.depths))
    }

    @Test fun demoScenesAreSane() {
        val play = GameState(); play.demoScene("play")
        assertTrue("play remaining=${play.grid.remainingGrains}", play.grid.remainingGrains in 100_000 until 1_000_000L)
        assertEquals(2, play.bots.size)
        val radar = GameState(); radar.demoScene("radar")
        assertTrue("radar remaining=${radar.grid.remainingGrains}", radar.radarActive)
        assertTrue("radar remaining=${radar.grid.remainingGrains}", radar.grid.remainingGrains <= 20_000)
        val victory = GameState(); victory.demoScene("victory")
        assertEquals(0L, victory.grid.remainingGrains)
        assertTrue(victory.won)
    }
}
