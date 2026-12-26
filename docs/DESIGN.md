# Grain Zero — Design (revised from the original spec)

A landscape tablet incremental: a 1000×600 field of sand, depth 0–3 per cell,
exactly **1,000,000 grains**. 1 grain = 1 coin. Clear it all, with an S Pen
(pressure-sensitive) or a finger, to reach zero.

## Core loop

1. Sweep the pen/finger — sand comes off in layers, every grain is a coin.
2. Spend coins on wider/stronger tools and upgrades; buried relics pay bonuses.
3. Auto-bots keep clearing while you steer the big tools.
4. Under 2% remaining the radar pulses over the last clusters; at 0, victory.
5. "Next Dune" starts a fresh, slightly deeper field (new seed, lifetime stats kept).

A full clear is tuned for roughly one long sitting (~25–45 min active), not days:
the player sweep is the main engine, bots are support, and the endgame accelerates
instead of stalling.

## Tools (7)

| # | Tool | Shape | Base radius | Base power | Unlock |
|---|------|-------|-------------|------------|--------|
| 1 | Pebble Brush | circle | 7 | 1 | — |
| 2 | Palm Sweep | wide ellipse | 15×8 | 1 | 500 |
| 3 | Scraper | square | 13 | 2 | 3,500 |
| 4 | Vacuum | circle | 18 | 2 | 14,000 |
| 5 | Air Blower | horizontal band | 34×9 | 2 | 42,000 |
| 6 | Sonic Ring | ring | 36 (band 11) | 2 | 95,000 |
| 7 | Sun Lance | circle | 46 | 3 | 190,000 |

Shapes matter, not just radius: the band and ring clear edges and leftovers that a
big circle wastes on already-clean ground.

## Upgrades (5) — `cost = floor(base × growth^level)`

| Upgrade | Base | Growth | Max | Effect per level |
|---------|------|--------|-----|------------------|
| Radius | 150 | 1.55 | 15 | +10% brush radius (multiplicative, capped by max level) |
| Power | 220 | 1.62 | 12 | +0.25 fractional depth (see fix below) |
| Auto-Bot | 1,000 | 1.80 | 8 | +1 autonomous clearing bot |
| Radar | 900 | 1.90 | 5 | radar starts earlier, pings faster, markers sharpen |
| Relic Magnet | 500 | 1.55 | 10 | +20% relic bonus, +8% bot speed |

Total sink if you buy *everything*: ≈345k (tools) + ≈543k (upgrades) ≈ **888k**,
against 1,000,000 grains + ≈90k of relic bonuses. Maxing out is just possible near
the end; mid-game you must choose (bots vs. radius vs. next tool), but no choice
can permanently lock you out of finishing.

## Buried relics

24 relics are buried under depth ≥ 2 cells (coin caches, fossils, gems, one crown),
worth ≈90k coins total before Magnet. A relic is revealed and paid the moment its
cell reaches depth 0 — by you or by a bot — with a toast and a marker on the field.

## Endgame & replay

- Radar activates at **2% remaining** (earlier with Radar levels: +0.4%/level),
  pulsing rings over the densest remaining 40×40 blocks.
- **Final Cleanup** under 1%: all tools +50% radius, bots stop wandering and drive
  straight to the densest remaining clusters, radar markers become exact.
- Victory screen at 0 grains: time, coins earned, relics found, then **Next Dune**
  (new seed, +5% grains per dune up to a cap, fresh economy, lifetime stats kept)
  or keep admiring the clean basalt.

## What was fixed from the original spec, and why

1. **Economy that cannot stall.** The original prices (tools up to ~480k, bot
   growth 2.10) summed to well over the 1M-coin lifetime income, so late content
   was mathematically unreachable and hoarding beat playing. Prices/growth were
   re-derived from total income (above) and locked in with unit tests:
   everything is affordable before zero, each tool is affordable by the stage
   where it is useful, and no single upgrade line eats the whole budget.
2. **Power is fractional, not +1 depth per level.** Depth only goes to 3, so
   "+1 power" maxed the mechanic in two purchases and made tool power meaningless.
   Power now adds 0.25/level: the integer part always removes, the fraction is a
   per-cell chance (deterministic hash, no allocation). Every level is felt,
   none trivialises depth.
3. **The last percent is not a pixel hunt.** Original radar only woke at 1% and
   merely sparkled. Now: 2% start, cluster markers, Final Cleanup radius boost,
   and bots that hunt the leftovers for you. The end accelerates.
4. **Bots have a job and a speed limit.** Uncapped bots at brush speed would clear
   the field alone in minutes; decorative bots would be a coin trap. Bots tick at
   a fixed rate with a small brush (≈support income), seek dense sand by sampling,
   and only become hunters in the endgame. Their cost curve pays back over a run,
   not instantly and not never.
5. **Performance rules are structural.** One flat `ByteArray` (600k depths), one
   `IntArray` of pixels, one 1000×600 `Bitmap`; brushes write pixels directly and
   only the dirty rectangle is pushed with `Bitmap.setPixels`. No object per grain,
   no allocation in the brush loop, historical motion points interpolated so fast
   S Pen strokes have no gaps. Target 60–120 FPS on a tablet.
6. **Save that survives and stays small.** Binary format (magic + version), depths
   RLE-encoded then GZIP-compressed (typically tens of KB), written atomically
   (temp file + rename) every 15 s and on pause. Corrupt/missing save = fresh dune,
   never a crash. Coins, levels, unlocks, relics, seed, dune number and stats included.
7. **Pressure means something.** S Pen pressure scales radius (light = precise,
   hard = wide); finger is a fixed comfortable radius. The original spec read
   pressure but never said what it did.
8. **A reason to play again.** The original ended at zero. Next Dune reseeds the
   field, deepens it slightly, and keeps lifetime records — replay without
   carrying over a broken economy.
