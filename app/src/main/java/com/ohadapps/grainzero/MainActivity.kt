package com.ohadapps.grainzero

import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private val Bg = Color(0xFF171512)
private val Panel = Color(0xFF201D18)
private val PanelEdge = Color(0xFF3A342A)
private val Sand = Color(0xFFE6C28B)
private val Amber = Color(0xFFD4A359)
private val Cream = Color(0xFFF0E6D2)
private val Muted = Color(0xFF9A8F7A)
private val RadarRed = Color(0xFFE4572E)
private val BotTeal = Color(0xFF7FB5A8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val demo = intent?.getStringExtra("demo")
        setContent { GrainZeroApp(demo) }
    }
}

/** Soft looping sand-noise whose volume follows how much sand is moving. */
private class BrushSound {
    private var track: AudioTrack? = null
    var enabled = true
    fun start() {
        if (!enabled || track != null) return
        try {
            val rate = 22050
            val n = rate // 1s loop
            val buf = ShortArray(n)
            var lp = 0f
            val rnd = kotlin.random.Random(7)
            for (i in 0 until n) {
                val white = rnd.nextFloat() * 2f - 1f
                lp += 0.18f * (white - lp) // crude low-pass = sand hiss, not static
                buf[i] = (lp * 9000).toInt().toShort()
            }
            val t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(n * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            t.write(buf, 0, n)
            t.setLoopPoints(0, n, -1)
            t.setVolume(0f)
            t.play()
            track = t
        } catch (_: Exception) { track = null }
    }
    fun setLevel(level: Float) {
        try { track?.setVolume(level.coerceIn(0f, 0.55f)) } catch (_: Exception) {}
    }
    fun stop() {
        try { track?.pause(); track?.flush(); track?.release() } catch (_: Exception) {}
        track = null
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun GrainZeroApp(demo: String?) {
    val context = LocalContext.current
    val view = LocalView.current
    val game = remember { GameState() }
    val sound = remember { BrushSound() }
    var soundOn by remember { mutableStateOf(true) }
    var frame by remember { mutableLongStateOf(0L) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var brushPos by remember { mutableStateOf<Offset?>(null) } // board coords
    var brushRadius by remember { mutableFloatStateOf(7f) }
    var brushDown by remember { mutableStateOf(false) }
    var confirmNew by remember { mutableStateOf(false) }
    var victoryDismissed by remember { mutableStateOf(false) }
    var started by remember { mutableStateOf(false) }
    val saveFile = remember { File(context.filesDir, "grain-zero-save.gz") }
    val bitmap = remember {
        Bitmap.createBitmap(game.grid.width, game.grid.height, Bitmap.Config.ARGB_8888)
    }

    LaunchedEffect(Unit) {
        if (demo != null) {
            game.demoScene(demo)
        } else if (!game.loadFromFile(saveFile)) {
            game.newDune(System.currentTimeMillis(), 1, keepLifetime = false)
        }
        game.grid.repaintAll()
        started = true
        frame++
    }

    // Save on pause (never in demo, so screenshots can't clobber a real game).
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, demo) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && demo == null && started) game.saveTo(saveFile)
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs); sound.stop() }
    }

    // Main loop: bots, radar, autosave, redraw only when something moves.
    LaunchedEffect(started) {
        if (!started) return@LaunchedEffect
        var last = withFrameMillis { it }
        var sinceSave = 0f
        var lastToastAt = 0L
        while (true) {
            val t = withFrameMillis { it }
            val dt = ((t - last) / 1000f).coerceIn(0f, 0.05f)
            last = t
            nowMs = System.currentTimeMillis()
            game.tick(dt)
            sinceSave += dt
            if (demo == null && sinceSave >= 15f) { sinceSave = 0f; game.saveTo(saveFile) }
            val toastAt = game.toast?.atMs ?: 0L
            if (toastAt != lastToastAt) {
                lastToastAt = toastAt
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                if (game.won) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            }
            val toastAlive = game.toast != null && nowMs - (game.toast?.atMs ?: 0) < 3600
            if (game.bots.isNotEmpty() || game.radarActive || brushDown || toastAlive ||
                game.grid.hasDirty || game.finalCleanup
            ) frame++
        }
    }

    fun nextDune() {
        game.newDune(System.currentTimeMillis(), game.dune + 1, keepLifetime = true)
        victoryDismissed = false
        if (demo == null) game.saveTo(saveFile)
        frame++
    }

    Row(Modifier.fillMaxSize().background(Bg)) {
        // ---------- board column ----------
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 14.dp, top = 10.dp, bottom = 12.dp, end = 10.dp)) {
            Hud(game, frame)
            Spacer(Modifier.height(8.dp))
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val density = LocalDensity.current
                val availW = with(density) { maxWidth.toPx() }
                val availH = with(density) { maxHeight.toPx() }
                val scale = min(availW / game.grid.width, availH / game.grid.height)
                val boardW = (game.grid.width * scale).toInt()
                val boardH = (game.grid.height * scale).toInt()
                var canvasSize by remember { mutableStateOf(IntSize(boardW, boardH)) }
                var lastPoint by remember { mutableStateOf<Offset?>(null) }
                var grainsThisStroke by remember { mutableLongStateOf(0L) }

                Box(
                    Modifier.align(Alignment.Center)
                        .size(with(density) { boardW.toDp() }, with(density) { boardH.toDp() })
                        .clip(RoundedCornerShape(6.dp))
                        .border(1.dp, PanelEdge, RoundedCornerShape(6.dp))
                ) {
                    Canvas(
                        Modifier.fillMaxSize()
                            .onSizeChanged { canvasSize = it }
                            .pointerInteropFilter { event ->
                                val w = canvasSize.width.coerceAtLeast(1)
                                val h = canvasSize.height.coerceAtLeast(1)
                                fun toBoard(x: Float, y: Float) = Offset(
                                    x / w * game.grid.width, y / h * game.grid.height)
                                fun pressureScale(p: Float): Float =
                                    when (event.getToolType(0)) {
                                        MotionEvent.TOOL_TYPE_STYLUS ->
                                            0.55f + 0.85f * p.coerceIn(0f, 1f)
                                        MotionEvent.TOOL_TYPE_ERASER -> 1.6f
                                        else -> 1f
                                    }
                                fun strokeTo(point: Offset, pScale: Float) {
                                    val radius = game.currentRadius(pScale).toFloat()
                                    brushRadius = radius
                                    val from = lastPoint
                                    if (from == null) {
                                        grainsThisStroke += game.playerBrush(
                                            point.x.toInt(), point.y.toInt(), pScale)
                                    } else {
                                        val dist = GrainGrid.dist(from.x, from.y, point.x, point.y)
                                        val step = max(2f, radius * 0.4f)
                                        val steps = max(1, (dist / step).toInt())
                                        for (i in 1..steps) {
                                            val f = i.toFloat() / steps
                                            grainsThisStroke += game.playerBrush(
                                                (from.x + (point.x - from.x) * f).toInt(),
                                                (from.y + (point.y - from.y) * f).toInt(), pScale)
                                        }
                                    }
                                    lastPoint = point
                                    brushPos = point
                                    sound.setLevel(0.08f + min(0.45f, grainsThisStroke / 60000f))
                                    frame++
                                }
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> {
                                        brushDown = true; grainsThisStroke = 0
                                        lastPoint = null
                                        if (soundOn) sound.start()
                                        strokeTo(toBoard(event.x, event.y), pressureScale(event.pressure))
                                    }
                                    MotionEvent.ACTION_MOVE -> {
                                        // Replay historical points so fast pen strokes have no gaps.
                                        for (i in 0 until event.historySize) {
                                            strokeTo(
                                                toBoard(event.getHistoricalX(i), event.getHistoricalY(i)),
                                                pressureScale(event.getHistoricalPressure(i)))
                                        }
                                        strokeTo(toBoard(event.x, event.y), pressureScale(event.pressure))
                                    }
                                    MotionEvent.ACTION_HOVER_MOVE -> {
                                        brushPos = toBoard(event.x, event.y)
                                        brushRadius = game.currentRadius(pressureScale(event.pressure)).toFloat()
                                        frame++
                                    }
                                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                        brushDown = false; lastPoint = null
                                        sound.setLevel(0f); sound.stop()
                                        if (demo == null) game.saveTo(saveFile)
                                        frame++
                                    }
                                }
                                true
                            }
                    ) {
                        frame // read: redraw when the loop bumps it
                        val grid = game.grid
                        if (grid.hasDirty) {
                            bitmap.setPixels(
                                grid.pixels,
                                grid.dirtyMinY * grid.width + grid.dirtyMinX,
                                grid.width,
                                grid.dirtyMinX, grid.dirtyMinY,
                                grid.dirtyMaxX - grid.dirtyMinX + 1,
                                grid.dirtyMaxY - grid.dirtyMinY + 1,
                            )
                            grid.clearDirty()
                        }
                        drawImage(
                            bitmap.asImageBitmap(),
                            dstOffset = IntOffset.Zero,
                            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                            filterQuality = FilterQuality.None,
                        )
                        val sx = size.width / grid.width
                        val sy = size.height / grid.height
                        val tSec = nowMs / 1000f

                        // Found relics: small cream diamonds.
                        for (relic in game.relics) {
                            if (!relic.found) continue
                            val c = Offset(relic.x * sx, relic.y * sy)
                            val r = 5f
                            drawLine(Cream, Offset(c.x, c.y - r), Offset(c.x + r, c.y), 1.6f)
                            drawLine(Cream, Offset(c.x + r, c.y), Offset(c.x, c.y + r), 1.6f)
                            drawLine(Cream, Offset(c.x, c.y + r), Offset(c.x - r, c.y), 1.6f)
                            drawLine(Cream, Offset(c.x - r, c.y), Offset(c.x, c.y - r), 1.6f)
                        }
                        // Fresh relic pulse.
                        game.lastRelicAt?.let { (rx, ry) ->
                            val age = (nowMs - game.lastRelicAtMs) / 1000f
                            if (age < 2.5f) {
                                drawCircle(
                                    Sand, radius = 10f + age * 46f,
                                    center = Offset(rx * sx, ry * sy),
                                    alpha = (1f - age / 2.5f).coerceIn(0f, 1f),
                                    style = Stroke(2.5f))
                            }
                        }
                        // Radar pulses over remaining clusters.
                        if (game.radarActive || game.finalCleanup) {
                            val ping = Economy.radarPingSeconds(game.level("radar"))
                            val phase = (tSec % ping) / ping
                            for ((cx, cy, grains) in game.radarClusters) {
                                val center = Offset(cx * sx, cy * sy)
                                val base = 14f + min(30f, grains / 40f)
                                drawCircle(RadarRed, base + phase * 34f, center,
                                    alpha = (1f - phase) * 0.85f, style = Stroke(2.5f))
                                drawCircle(RadarRed, 3.5f, center, alpha = 0.95f)
                                if (game.finalCleanup || game.level("radar") >= 3) {
                                    drawCircle(RadarRed, base, center, alpha = 0.35f, style = Stroke(1.2f))
                                }
                            }
                        }
                        // Bots.
                        for (bot in game.bots) {
                            val c = Offset(bot.x * sx, bot.y * sy)
                            drawCircle(BotTeal, 8f * sx, c, alpha = 0.16f)
                            drawCircle(BotTeal, 7f, c)
                            drawCircle(Bg, 7f, c, style = Stroke(1.6f))
                            drawLine(Bg, c, Offset(
                                c.x + kotlin.math.cos(bot.heading) * 6f,
                                c.y + kotlin.math.sin(bot.heading) * 6f), 2.4f)
                            drawCircle(Cream, 2f, c)
                        }
                        // Brush cursor in the tool's shape.
                        brushPos?.let { p ->
                            val c = Offset(p.x * sx, p.y * sy)
                            val r = brushRadius * sx
                            val col = if (brushDown) Sand else Cream
                            when (game.tool.shape) {
                                BrushShape.ELLIPSE -> drawOval(col,
                                    topLeft = Offset(c.x - r, c.y - r * 0.55f),
                                    size = Size(r * 2, r * 1.1f), alpha = 0.8f, style = Stroke(1.8f))
                                BrushShape.SQUARE -> drawRect(col,
                                    topLeft = Offset(c.x - r, c.y - r),
                                    size = Size(r * 2, r * 2), alpha = 0.8f, style = Stroke(1.8f))
                                BrushShape.BAND -> drawRect(col,
                                    topLeft = Offset(c.x - r, c.y - r * 0.28f),
                                    size = Size(r * 2, r * 0.56f), alpha = 0.8f, style = Stroke(1.8f))
                                BrushShape.RING -> {
                                    drawCircle(col, r, c, alpha = 0.8f, style = Stroke(1.8f))
                                    drawCircle(col, r * 0.7f, c, alpha = 0.55f, style = Stroke(1.4f))
                                }
                                BrushShape.CIRCLE -> drawCircle(col, r, c, alpha = 0.8f, style = Stroke(1.8f))
                            }
                            drawCircle(col, 2f, c, alpha = 0.9f)
                        }
                        // Gentle vignette pulse while Final Cleanup runs.
                        if (game.finalCleanup) {
                            val a = 0.10f + 0.06f * sin(tSec * 3.2f)
                            drawRect(RadarRed, alpha = a, style = Stroke(5f))
                        }
                    }

                    // Toast
                    val toast = game.toast
                    if (toast != null && nowMs - toast.atMs < 3600) {
                        Box(
                            Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp)
                                .clip(RoundedCornerShape(20.dp)).background(Color(0xE6201D18))
                                .border(1.dp, Amber, RoundedCornerShape(20.dp))
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) { Text(toast.text, color = Sand, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                    }

                    // Victory overlay
                    if (game.won && !victoryDismissed) {
                        Box(Modifier.fillMaxSize().background(Color(0xB3171512)),
                            contentAlignment = Alignment.Center) {
                            Column(
                                Modifier.clip(RoundedCornerShape(14.dp)).background(Panel)
                                    .border(1.dp, Amber, RoundedCornerShape(14.dp))
                                    .padding(horizontal = 44.dp, vertical = 30.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text("ZERO", color = Sand, fontSize = 64.sp,
                                    fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
                                    letterSpacing = 10.sp)
                                Text("Dune ${game.dune} cleared — every last grain.",
                                    color = Cream, fontSize = 16.sp)
                                Spacer(Modifier.height(14.dp))
                                Text(
                                    "Time ${GameState.fmtTime(game.playSeconds)}   ·   " +
                                        "Earned ${GameState.fmt(game.lifetimeEarned)} coins   ·   " +
                                        "Relics ${game.relics.count { it.found }}/${game.relics.size}",
                                    color = Muted, fontSize = 14.sp)
                                Spacer(Modifier.height(22.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Button(
                                        onClick = { nextDune() },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Amber, contentColor = Bg),
                                    ) { Text("Next Dune (+5% grains)", fontWeight = FontWeight.Bold) }
                                    TextButton(onClick = { victoryDismissed = true }) {
                                        Text("Admire the basalt", color = Sand)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---------- shop panel ----------
        ShopPanel(
            game = game, frame = frame, soundOn = soundOn,
            onToggleSound = { soundOn = it; sound.enabled = it; if (!it) sound.stop() },
            onChanged = { frame++; if (demo == null) game.saveTo(saveFile) },
            onNewDune = { confirmNew = true },
        )
    }

    if (confirmNew) {
        AlertDialog(
            onDismissRequest = { confirmNew = false },
            containerColor = Panel,
            title = { Text("Abandon this dune?", color = Cream) },
            text = {
                Text("A fresh dune starts with 0 coins and no tools/upgrades. " +
                    "Lifetime records are kept.", color = Muted)
            },
            confirmButton = {
                TextButton(onClick = { confirmNew = false; nextDune() }) {
                    Text("Start fresh", color = RadarRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmNew = false }) { Text("Keep clearing", color = Sand) }
            },
        )
    }
}

@Composable
private fun Hud(game: GameState, frame: Long) {
    frame // refresh with the loop
    Column {
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth()) {
            Column {
                Text("G R A I N   Z E R O", color = Muted, fontSize = 11.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(GameState.fmt(game.coins), color = Sand, fontSize = 34.sp,
                        fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(6.dp))
                    Text("coins", color = Muted, fontSize = 14.sp,
                        modifier = Modifier.padding(bottom = 6.dp))
                }
            }
            Spacer(Modifier.weight(1f))
            HudStat("REMAINING", GameState.fmt(game.grid.remainingGrains))
            Spacer(Modifier.width(22.dp))
            HudStat("CLEARED", "%.2f%%".format(game.clearedFraction * 100))
            Spacer(Modifier.width(22.dp))
            HudStat("DUNE", game.dune.toString())
            Spacer(Modifier.width(22.dp))
            HudStat("TIME", GameState.fmtTime(game.playSeconds))
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)).background(PanelEdge)) {
            Box(
                Modifier.fillMaxWidth(game.clearedFraction.toFloat().coerceIn(0f, 1f))
                    .fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(Amber)
            )
        }
        val status = when {
            game.won -> "Zero reached."
            game.finalCleanup -> "FINAL CLEANUP — tools +50% radius, bots hunt the last grains."
            game.radarActive -> "Radar active — pulsing over the last clusters."
            else -> "Sweep with S Pen (pressure = width) or finger. 1 grain = 1 coin."
        }
        Text(status, color = if (game.finalCleanup) RadarRed else Muted,
            fontSize = 12.5.sp, modifier = Modifier.padding(top = 5.dp))
    }
}

@Composable
private fun HudStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.End) {
        Text(label, color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        Text(value, color = Cream, fontSize = 21.sp,
            fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ShopPanel(
    game: GameState, frame: Long, soundOn: Boolean,
    onToggleSound: (Boolean) -> Unit, onChanged: () -> Unit, onNewDune: () -> Unit,
) {
    frame
    Column(
        Modifier.width(318.dp).fillMaxHeight().background(Panel)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("EXCAVATION KIT", color = Muted, fontSize = 11.sp,
                fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
            Spacer(Modifier.weight(1f))
            Text(if (soundOn) "Sound on" else "Sound off", color = Sand, fontSize = 12.5.sp,
                modifier = Modifier.clickable { onToggleSound(!soundOn) }.padding(4.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text("TOOLS", color = Cream, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        Spacer(Modifier.height(6.dp))
        Economy.TOOLS.forEachIndexed { i, tool ->
            val unlocked = game.unlockedTools[i]
            val selected = game.selectedTool == i
            val affordable = game.coins >= tool.unlockCost
            val radius = Economy.effectiveRadius(tool, game.level("radius"), game.finalCleanup)
            val power = Economy.effectivePower(tool, game.level("power"))
            ShopCard(
                title = tool.name,
                subtitle = "${tool.blurb}\nr $radius · power ${"%.2f".format(power)}".trim(),
                right = when {
                    selected -> "IN HAND"
                    unlocked -> "EQUIP"
                    else -> "${GameState.fmt(tool.unlockCost)} ¢"
                },
                highlighted = selected,
                enabledLook = unlocked || affordable,
                onClick = {
                    if (unlocked) { game.selectedTool = i; onChanged() }
                    else if (game.buyTool(i)) onChanged()
                },
            )
            Spacer(Modifier.height(6.dp))
        }

        Spacer(Modifier.height(8.dp))
        Text("UPGRADES", color = Cream, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        Spacer(Modifier.height(6.dp))
        Economy.UPGRADES.forEachIndexed { i, def ->
            val lvl = game.upgradeLevels[i]
            val maxed = lvl >= def.maxLevel
            val cost = if (maxed) 0 else Economy.cost(def, lvl)
            val pips = "●".repeat(lvl) + "○".repeat(def.maxLevel - lvl)
            ShopCard(
                title = "${def.name}  ·  Lv $lvl/${def.maxLevel}",
                subtitle = "${def.blurb}\n$pips",
                right = if (maxed) "MAX" else "${GameState.fmt(cost)} ¢",
                highlighted = false,
                enabledLook = !maxed && game.coins >= cost,
                onClick = { if (game.buyUpgrade(i)) onChanged() },
            )
            Spacer(Modifier.height(6.dp))
        }

        Spacer(Modifier.height(8.dp))
        val found = game.relics.count { it.found }
        Text("RELICS  $found/${game.relics.size} buried treasures found",
            color = Muted, fontSize = 12.5.sp)
        Text("Depth legend:  pale = 1 · dune = 2 · deep crest = 3 · basalt = 0",
            color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(14.dp))
        TextButton(onClick = onNewDune) {
            Text("Abandon dune / start fresh", color = RadarRed, fontSize = 13.sp)
        }
        Text("Autosaves every 15s. Progress is stored on this tablet only.",
            color = Muted, fontSize = 11.5.sp)
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun ShopCard(
    title: String, subtitle: String, right: String,
    highlighted: Boolean, enabledLook: Boolean, onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (highlighted) Color(0xFF33291A) else Bg)
            .border(1.dp, if (highlighted) Amber else PanelEdge, RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabledLook || highlighted) Cream else Muted,
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Muted, fontSize = 11.5.sp, lineHeight = 15.sp)
        }
        Spacer(Modifier.width(8.dp))
        Text(right, color = if (highlighted) Sand else if (enabledLook) Amber else Muted,
            fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
    }
}
