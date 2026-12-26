# Grain Zero

A landscape tablet incremental: **1,000,000 grains of sand. 1 grain = 1 coin. Reach zero.**

Sweep an S Pen (pressure controls width) or a finger across a 1000×600 dune field,
strip it layer by layer, buy wider tools and upgrades, unearth buried relics, and
let autonomous bots hunt the last grains with you under a pulsing radar.

## Download

Grab the latest APK from the [Releases page](https://github.com/Ohad-apps/grain-zero/releases)
(`grain-zero.apk`), install it on an Android tablet (allow installs from your browser/files
app if asked), and start sweeping. Android 8.0+; landscape; S Pen supported but not required.

## How to play

- **Sweep** the pen/finger to clear sand. Every grain is a coin. Light pen pressure =
  narrow and precise, hard pressure = wide. The eraser end is extra wide.
- **Tools (7):** Pebble Brush → Palm Sweep → Scraper → Vacuum → Air Blower →
  Sonic Ring → Sun Lance. Different shapes for different leftovers.
- **Upgrades (5):** Radius, fractional Power, Auto-Bots, Radar, Relic Magnet.
  Cost is `floor(base × growth^level)`.
- **Relics:** 24 treasures buried under deep sand pay coin bonuses when uncovered.
- **Endgame:** under 2% remaining the radar pulses over the last clusters; under 1%,
  Final Cleanup boosts tool radius and bots hunt the leftovers directly.
- **Zero** wins the dune. Take the Next Dune (+5% grains, new seed) and go again.
- Progress autosaves on the tablet every 15 seconds (compressed binary, tens of KB).

Design notes and the balance derivation live in [docs/DESIGN.md](docs/DESIGN.md).

## Tech

Kotlin + Jetpack Compose, single activity, no network, no accounts.
The field is one flat `ByteArray` of depths (0–3) and one `IntArray` of pixels
pushed to a 1000×600 `Bitmap` via dirty-rectangle `setPixels` — no object per
grain, no allocation in the brush loop, historical motion points interpolated
so fast pen strokes never gap. Target 60–120 FPS.

## Build

```bash
gradle :app:testDebugUnitTest   # engine + economy + save tests
gradle :app:assembleDebug       # APK in app/build/outputs/apk/debug/
```

CI builds the APK, runs unit tests, publishes a Release, and captures landscape
emulator screenshots (play / radar / victory demo scenes via intent extras).

## License

MIT — see [LICENSE](LICENSE).
