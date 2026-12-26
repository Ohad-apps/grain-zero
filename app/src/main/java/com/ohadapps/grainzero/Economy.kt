package com.ohadapps.grainzero

import kotlin.math.floor
import kotlin.math.pow

data class ToolDef(
    val id: String, val name: String, val shape: BrushShape,
    val baseRadius: Int, val basePower: Float, val unlockCost: Long,
    val blurb: String,
)

data class UpgradeDef(
    val id: String, val name: String, val baseCost: Long,
    val growth: Double, val maxLevel: Int, val blurb: String,
)

data class RelicDef(val name: String, val value: Long)

/**
 * All balance numbers in one place. See docs/DESIGN.md for the derivation:
 * total sink (~888k) fits inside lifetime income (1,000,000 grains + relics),
 * which the original spec's prices did not.
 */
object Economy {
    const val BOARD_GRAINS = 1_000_000L

    val TOOLS = listOf(
        ToolDef("pebble", "Pebble Brush", BrushShape.CIRCLE, 7, 1f, 0, "Precise circle. Light pen, small sweep."),
        ToolDef("palm", "Palm Sweep", BrushShape.ELLIPSE, 15, 1f, 500, "Wide ellipse for open dunes."),
        ToolDef("scraper", "Scraper", BrushShape.SQUARE, 13, 2f, 3_500, "Square blade, bites two layers."),
        ToolDef("vacuum", "Vacuum", BrushShape.CIRCLE, 18, 2f, 14_000, "Big circle, two layers deep."),
        ToolDef("blower", "Air Blower", BrushShape.BAND, 34, 2f, 42_000, "Long horizontal band. Edges fear it."),
        ToolDef("ring", "Sonic Ring", BrushShape.RING, 36, 2f, 95_000, "A ring that strips its circumference."),
        ToolDef("lance", "Sun Lance", BrushShape.CIRCLE, 46, 3f, 190_000, "Three layers. The dune-ender."),
    )

    val UPGRADES = listOf(
        UpgradeDef("radius", "Radius", 150, 1.55, 15, "+10% brush radius per level"),
        UpgradeDef("power", "Power", 220, 1.62, 12, "+0.25 depth per level (fractional)"),
        UpgradeDef("bot", "Auto-Bot", 1_000, 1.80, 8, "+1 autonomous clearing bot"),
        UpgradeDef("radar", "Radar", 900, 1.90, 5, "Earlier, faster last-grain radar"),
        UpgradeDef("magnet", "Relic Magnet", 500, 1.55, 10, "+20% relic bonus, +8% bot speed"),
    )

    /** 24 buried relics, 120k coins before Magnet. */
    val RELICS: List<RelicDef> = buildList {
        repeat(10) { add(RelicDef("Coin Cache", 1_500)) }
        repeat(7) { add(RelicDef("Amber Fossil", 4_000)) }
        repeat(5) { add(RelicDef("Desert Gem", 9_000)) }
        add(RelicDef("Glass Scarab", 14_000))
        add(RelicDef("Crown of the First Dune", 18_000))
    }

    fun cost(def: UpgradeDef, level: Int): Long =
        if (level >= def.maxLevel) Long.MAX_VALUE
        else floor(def.baseCost * def.growth.pow(level)).toLong()

    fun totalToolCost(): Long = TOOLS.sumOf { it.unlockCost }
    fun totalUpgradeCost(): Long = UPGRADES.sumOf { def ->
        (0 until def.maxLevel).sumOf { cost(def, it) }
    }
    fun totalRelicValue(): Long = RELICS.sumOf { it.value }

    /** Effective brush radius for a tool at a Radius level (+ optional Final Cleanup boost). */
    fun effectiveRadius(tool: ToolDef, radiusLevel: Int, finalCleanup: Boolean): Int {
        var r = tool.baseRadius * 1.10.pow(radiusLevel)
        if (finalCleanup) r *= 1.5
        return r.toInt().coerceAtLeast(2)
    }

    /** Effective fractional power: tool base + 0.25 per Power level. */
    fun effectivePower(tool: ToolDef, powerLevel: Int): Float =
        tool.basePower + 0.25f * powerLevel

    /** Radar wakes at 2% remaining, +0.4% per Radar level. */
    fun radarThresholdFraction(radarLevel: Int): Double = 0.02 + 0.004 * radarLevel

    /** Ping interval seconds: 2.4s down to 0.8s. */
    fun radarPingSeconds(radarLevel: Int): Float = (2.4f - 0.32f * radarLevel).coerceAtLeast(0.8f)

    fun relicPayout(base: Long, magnetLevel: Int): Long =
        floor(base * (1.0 + 0.20 * magnetLevel)).toLong()

    fun botSpeedCellsPerSec(magnetLevel: Int): Float = 85f * (1f + 0.08f * magnetLevel)

    /** Grains for dune N (1-based): +5% per dune, capped at +50%. */
    fun grainsForDune(dune: Int): Long {
        val mult = 1.0 + 0.05 * (dune - 1).coerceIn(0, 10)
        return floor(BOARD_GRAINS * mult).toLong()
    }
}
