package com.example.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.CellStats
import com.example.model.ChordOverlay
import com.example.model.FretCoord
import com.example.model.FretboardPosition
import com.example.model.GuitarTheory
import com.example.model.LabelMode
import com.example.model.ScaleMode
import com.example.model.TrainingMode
import com.example.ui.theme.ActivePressWhite
import com.example.ui.theme.BoneNutIvory
import com.example.ui.theme.BoneNutShadow
import com.example.ui.theme.ChordRingCyan
import com.example.ui.theme.ChordRingGold
import com.example.ui.theme.FeedbackCoralRed
import com.example.ui.theme.FretWireBright
import com.example.ui.theme.FretWireDark
import com.example.ui.theme.FretWireMid
import com.example.ui.theme.InlayPearlCore
import com.example.ui.theme.InlayPearlRim
import com.example.ui.theme.MasteryEmerald
import com.example.ui.theme.NeckBinding
import com.example.ui.theme.PhosphorBronzeCore
import com.example.ui.theme.PhosphorBronzeHighlight
import com.example.ui.theme.PhosphorBronzeShadow
import com.example.ui.theme.PlainSteelCore
import com.example.ui.theme.PlainSteelHighlight
import com.example.ui.theme.PlainSteelShadow
import com.example.ui.theme.RosewoodDark
import com.example.ui.theme.RosewoodGrain
import com.example.ui.theme.RosewoodLight
import com.example.ui.theme.RosewoodMid
import com.example.ui.theme.ScaleKleinBlue
import com.example.ui.theme.ScaleSkyBlue
import com.example.ui.theme.StudioCharcoal
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.TonicAmberGlow
import com.example.ui.theme.TonicAmberGold
import com.example.ui.theme.TonicTextDark
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

data class FretboardVisualState(
    val mode: TrainingMode,
    val position: FretboardPosition,
    val scaleMode: ScaleMode,
    val labelMode: LabelMode,
    val chordOverlay: ChordOverlay,
    val heatmapEnabled: Boolean,
    val rootOffset: Int = 0,
    val activePositionNotes: Map<FretCoord, Int>,
    val cellStats: Map<FretCoord, CellStats>,
    val playbackHighlightCoord: FretCoord? = null,
    val quizTargetCoord: FretCoord? = null,
    val quizTargetStringIndex: Int? = null,
    val revealedCorrectCoords: Set<FretCoord> = emptySet(),
    val unisonGhostCoords: Set<FretCoord> = emptySet(),
    val wrongFlashCoord: FretCoord? = null,
    val lastPressedCoord: FretCoord? = null,
    val lastPressedTimeMs: Long = 0L,
    val stringPluckTimesMs: LongArray = LongArray(GuitarTheory.STRING_COUNT),
    val stringPluckFrets: IntArray = IntArray(GuitarTheory.STRING_COUNT),
    val scrollFocusFret: Float = 0f,
    val scrollTriggerToken: Int = 0
)

private val SINGLE_INLAY_FRETS = setOf(3, 5, 7, 9, 15)
private const val DOUBLE_INLAY_FRET = 12
private const val VIBRATION_DURATION_MS = 240L
private const val PRESS_GLOW_DURATION_MS = 320L

/**
 * Computes compressed 12-TET fret boundary X positions in virtual neck coordinates.
 * Index 0..16 gives 16 intervals: [0]..[1] = open string / nut zone, [f]..[f+1] = fret f (1..15).
 */
private fun computeFretEdges(viewportWidthPx: Float): FloatArray {
    // Show ~5.6 fret widths across the landscape screen to maximize touch target size
    val baseFretPx = (viewportWidthPx / 5.45f).coerceAtLeast(110f)
    val edges = FloatArray(GuitarTheory.FRET_COUNT + 1)
    edges[0] = 0f
    // Open string zone (0 fret) generously wide for zero-latency open-string taps
    edges[1] = baseFretPx * 0.78f
    for (f in 1..GuitarTheory.MAX_FRET) {
        // Moderately compressed 12-TET ratio (0.52 exponent) keeps high frets comfortably tappable
        val ratio = 2.0.pow(-((f - 1) * 0.52) / 12.0).toFloat()
        edges[f + 1] = edges[f] + baseFretPx * ratio
    }
    return edges
}

private fun fretForVirtualX(virtualX: Float, edges: FloatArray): Int {
    for (f in 0..GuitarTheory.MAX_FRET) {
        if (virtualX <= edges[f + 1]) return f
    }
    return GuitarTheory.MAX_FRET
}

@Composable
fun RealisticFretboard(
    state: FretboardVisualState,
    onFretPressed: (FretCoord) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()

    val currentOnFretPressed by rememberUpdatedState(onFretPressed)
    val currentState by rememberUpdatedState(state)

    // Frame animation clock runs ONLY while strings are vibrating or press glow is active
    var frameClockMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val latestAnimStart = remember(state.stringPluckTimesMs, state.lastPressedTimeMs) {
        maxOf(state.lastPressedTimeMs, state.stringPluckTimesMs.maxOrNull() ?: 0L)
    }

    LaunchedEffect(latestAnimStart) {
        if (latestAnimStart <= 0L) return@LaunchedEffect
        val endMs = latestAnimStart + maxOf(VIBRATION_DURATION_MS, PRESS_GLOW_DURATION_MS) + 40L
        while (true) {
            val now = System.currentTimeMillis()
            frameClockMs = now
            if (now >= endMs) break
            withFrameNanos { }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(NeckBinding)
    ) {
        val viewportWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val fretEdges = remember(viewportWidthPx) { computeFretEdges(viewportWidthPx) }
        val totalNeckWidthPx = fretEdges.last()
        val maxScrollPx = (totalNeckWidthPx - viewportWidthPx).coerceAtLeast(0f)

        val scrollOffset = remember { Animatable(0f) }

        // Smoothly glide neck when position capsule or focus target changes
        LaunchedEffect(state.scrollFocusFret, state.scrollTriggerToken, maxScrollPx) {
            val fretIndex = state.scrollFocusFret.toInt().coerceIn(0, GuitarTheory.MAX_FRET)
            val frac = (state.scrollFocusFret - fretIndex).coerceIn(0f, 1f)
            val rawTarget = if (fretIndex < GuitarTheory.MAX_FRET) {
                fretEdges[fretIndex] + (fretEdges[fretIndex + 1] - fretEdges[fretIndex]) * frac
            } else {
                fretEdges[fretIndex]
            }
            val clampedTarget = rawTarget.coerceIn(0f, maxScrollPx)
            scrollOffset.animateTo(
                targetValue = clampedTarget,
                animationSpec = spring(
                    dampingRatio = 0.86f,
                    stiffness = Spring.StiffnessLow
                )
            )
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // Top Fret Number Ruler & Drag Rail (dragging here NEVER triggers notes/answers)
            FretNumberScrubberRail(
                fretEdges = fretEdges,
                scrollOffsetPx = scrollOffset.value,
                viewportWidthPx = viewportWidthPx,
                totalNeckWidthPx = totalNeckWidthPx,
                lockedRange = if (state.position == FretboardPosition.FULL) null else state.position.displayFretRange,
                onDragDelta = { delta ->
                    coroutineScope.launch {
                        scrollOffset.snapTo((scrollOffset.value - delta).coerceIn(0f, maxScrollPx))
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .testTag("fretboard_scroll_rail")
            )

            // Main Rosewood Interactive Fretboard Canvas
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                val textPaints = remember(density) { FretboardPaints(density.density) }

                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("guitar_fretboard_canvas")
                        .pointerInput(fretEdges, maxScrollPx) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val boardHeight = size.height.toFloat().coerceAtLeast(1f)
                                val laneHeight = boardHeight / GuitarTheory.STRING_COUNT.toFloat()

                                // Visual row 0 (top) = 1st string (index 5); row 5 (bottom) = 6th string (index 0)
                                val visualRow = (down.position.y / laneHeight).toInt()
                                    .coerceIn(0, GuitarTheory.STRING_COUNT - 1)
                                val stringIndex = (GuitarTheory.STRING_COUNT - 1) - visualRow
                                val virtualX = down.position.x + scrollOffset.value
                                val fret = fretForVirtualX(virtualX, fretEdges)

                                // Zero-latency press trigger + subtle haptic feedback
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                currentOnFretPressed(FretCoord(stringIndex, fret))

                                // Allow smooth horizontal neck panning if user continues dragging past slop
                                var prevX = down.position.x
                                var accumDrag = 0f
                                var isDraggingNeck = false
                                val slop = viewConfiguration.touchSlop

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    val dx = change.position.x - prevX
                                    prevX = change.position.x
                                    accumDrag += abs(dx)
                                    if (!isDraggingNeck && accumDrag > slop) {
                                        isDraggingNeck = true
                                    }
                                    if (isDraggingNeck) {
                                        change.consume()
                                        coroutineScope.launch {
                                            val next = (scrollOffset.value - dx).coerceIn(0f, maxScrollPx)
                                            scrollOffset.snapTo(next)
                                        }
                                    }
                                }
                            }
                        }
                ) {
                    drawAcousticFretboard(
                        state = currentState,
                        fretEdges = fretEdges,
                        scrollX = scrollOffset.value,
                        nowMs = frameClockMs,
                        paints = textPaints
                    )
                }
            }
        }
    }
}

@Composable
private fun FretNumberScrubberRail(
    fretEdges: FloatArray,
    scrollOffsetPx: Float,
    viewportWidthPx: Float,
    totalNeckWidthPx: Float,
    lockedRange: IntRange?,
    onDragDelta: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val numberPaint = remember(density) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 11f * density.density
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
    }

    Canvas(
        modifier = modifier
            .background(StudioCharcoal)
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, dragAmount ->
                    change.consume()
                    onDragDelta(dragAmount)
                }
            }
    ) {
        // Subtle viewport scrollbar indicator along the very top edge
        val trackHeight = 2.5.dp.toPx()
        drawRect(
            color = Color(0xFF1F2937),
            topLeft = Offset.Zero,
            size = Size(size.width, trackHeight)
        )
        if (totalNeckWidthPx > 0f) {
            val thumbFraction = (viewportWidthPx / totalNeckWidthPx).coerceIn(0.12f, 1f)
            val thumbWidth = size.width * thumbFraction
            val maxScroll = (totalNeckWidthPx - viewportWidthPx).coerceAtLeast(1f)
            val thumbStart = (scrollOffsetPx / maxScroll) * (size.width - thumbWidth)
            drawRoundRect(
                color = TonicAmberGold.copy(alpha = 0.78f),
                topLeft = Offset(thumbStart, 0f),
                size = Size(thumbWidth, trackHeight),
                cornerRadius = CornerRadius(trackHeight, trackHeight)
            )
        }

        // Fret numbers aligned with virtual fretboard positions
        val textBaselineY = size.height * 0.76f
        for (f in 0..GuitarTheory.MAX_FRET) {
            val left = fretEdges[f] - scrollOffsetPx
            val right = fretEdges[f + 1] - scrollOffsetPx
            if (right < -20f || left > size.width + 20f) continue

            val cx = (left + right) * 0.5f
            val inLocked = lockedRange == null || f in lockedRange
            val isInlayFret = f in SINGLE_INLAY_FRETS || f == DOUBLE_INLAY_FRET

            if (lockedRange != null && f in lockedRange) {
                drawRect(
                    color = TonicAmberGold.copy(alpha = 0.14f),
                    topLeft = Offset(left.coerceAtLeast(0f), trackHeight),
                    size = Size((right - left).coerceAtLeast(0f), size.height - trackHeight)
                )
            }

            numberPaint.color = when {
                f == 0 -> BoneNutIvory.toArgb()
                isInlayFret && inLocked -> TonicAmberGlow.toArgb()
                inLocked -> StudioTextPrimary.toArgb()
                else -> StudioTextSecondary.copy(alpha = 0.42f).toArgb()
            }

            val label = if (f == 0) "0·空" else f.toString()
            drawContext.canvas.nativeCanvas.drawText(label, cx, textBaselineY, numberPaint)
        }

        // Bottom hairline separating rail from rosewood neck
        drawLine(
            color = Color(0xFF0A0706),
            start = Offset(0f, size.height - 1f),
            end = Offset(size.width, size.height - 1f),
            strokeWidth = 1.5f
        )
    }
}

private sealed interface MarkerContent {
    data class Plain(val text: String) : MarkerContent
    data class NoteWithOctave(val letter: String, val octave: Int) : MarkerContent
    data class JianpuWithDots(val jianpu: String, val octaveShift: Int) : MarkerContent
    data class DualNoteAndJianpu(
        val letter: String,
        val octave: Int,
        val jianpu: String,
        val octaveShift: Int
    ) : MarkerContent
}

private class FretboardPaints(density: Float) {
    val primaryDark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        color = TonicTextDark.toArgb()
        textSize = 13.5f * density
    }
    val primaryLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        color = Color.White.toArgb()
        textSize = 13.5f * density
    }
    val primarySubDark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = TonicTextDark.copy(alpha = 0.78f).toArgb()
        textSize = 8.4f * density
    }
    val primarySubLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = Color.White.copy(alpha = 0.78f).toArgb()
        textSize = 8.4f * density
    }
    val dualTopDark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        color = TonicTextDark.toArgb()
        textSize = 10.8f * density
    }
    val dualTopLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        color = Color.White.toArgb()
        textSize = 10.8f * density
    }
    val dualSubDark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = TonicTextDark.copy(alpha = 0.72f).toArgb()
        textSize = 7.2f * density
    }
    val dualSubLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = Color.White.copy(alpha = 0.72f).toArgb()
        textSize = 7.2f * density
    }
    val dualBottomDark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = Color(0xFF451A03).toArgb()
        textSize = 9.4f * density
    }
    val dualBottomLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = Color(0xFFBAE6FD).toArgb()
        textSize = 9.4f * density
    }
    val stringBadge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = BoneNutIvory.copy(alpha = 0.72f).toArgb()
        textSize = 10f * density
    }
}

private fun DrawScope.drawAcousticFretboard(
    state: FretboardVisualState,
    fretEdges: FloatArray,
    scrollX: Float,
    nowMs: Long,
    paints: FretboardPaints
) {
    val w = size.width
    val h = size.height
    val laneHeight = h / GuitarTheory.STRING_COUNT.toFloat()

    // 1. Deep Rosewood Base Gradient (#2C1B15 -> #3E2723)
    drawRect(
        brush = Brush.verticalGradient(
            0.0f to RosewoodDark,
            0.22f to RosewoodMid,
            0.52f to RosewoodLight,
            0.80f to RosewoodMid,
            1.0f to RosewoodDark
        ),
        topLeft = Offset.Zero,
        size = Size(w, h)
    )

    // 2. Subtle Headstock Ebony Zone (left of Bone Nut, Fret 0 open strings)
    val nutX = fretEdges[1] - scrollX
    if (nutX > 0f) {
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color(0xFF18110E), Color(0xFF231814)),
                startX = (fretEdges[0] - scrollX).coerceAtLeast(0f),
                endX = nutX
            ),
            topLeft = Offset(0f, 0f),
            size = Size(nutX.coerceAtMost(w), h)
        )
    }

    // 3. Organic Procedural Rosewood Grain Lines
    val grainCount = 22
    for (g in 0 until grainCount) {
        val baseY = (g + 0.5f) * (h / grainCount)
        val waveAmp = (1.6f + (g % 4) * 0.9f)
        val isWarmStreak = g % 5 == 0
        val path = Path().apply {
            moveTo(0f, baseY)
            val steps = 8
            for (step in 1..steps) {
                val x = (w / steps) * step
                val worldX = x + scrollX
                val yOff = sin((worldX * 0.0055f + g * 1.13f).toDouble()).toFloat() * waveAmp
                lineTo(x, baseY + yOff)
            }
        }
        drawPath(
            path = path,
            color = if (isWarmStreak) Color(0xFF56362A).copy(alpha = 0.16f) else RosewoodGrain.copy(alpha = 0.34f),
            style = Stroke(width = if (isWarmStreak) 2.2f else 1.3f)
        )
    }

    // Top & bottom subtle neck edge bevel shadows
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color.Black.copy(alpha = 0.42f), Color.Transparent),
            startY = 0f,
            endY = 10.dp.toPx()
        ),
        size = Size(w, 10.dp.toPx())
    )
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f)),
            startY = h - 10.dp.toPx(),
            endY = h
        ),
        topLeft = Offset(0f, h - 10.dp.toPx()),
        size = Size(w, 10.dp.toPx())
    )

    // 4. Dim frets outside locked position so user clearly sees the active training box
    if (state.position != FretboardPosition.FULL) {
        val range = state.position.displayFretRange
        for (f in 0..GuitarTheory.MAX_FRET) {
            if (f !in range) {
                val left = fretEdges[f] - scrollX
                val right = fretEdges[f + 1] - scrollX
                if (right > 0f && left < w) {
                    drawRect(
                        color = Color.Black.copy(alpha = 0.26f),
                        topLeft = Offset(left.coerceAtLeast(0f), 0f),
                        size = Size((right.coerceAtMost(w) - left.coerceAtLeast(0f)).coerceAtLeast(0f), h)
                    )
                }
            }
        }
    }

    // Highlight target string lane in Find-Position Specific-String mode
    if (state.mode == TrainingMode.FIND_POSITION && state.quizTargetStringIndex != null) {
        val visualRow = (GuitarTheory.STRING_COUNT - 1) - state.quizTargetStringIndex
        val laneTop = visualRow * laneHeight
        drawRect(
            color = TonicAmberGold.copy(alpha = 0.13f),
            topLeft = Offset(0f, laneTop),
            size = Size(w, laneHeight)
        )
    }

    // 5. Mastery Heatmap Layer (when enabled)
    if (state.heatmapEnabled) {
        for (s in 0 until GuitarTheory.STRING_COUNT) {
            val visualRow = (GuitarTheory.STRING_COUNT - 1) - s
            val topY = visualRow * laneHeight
            for (f in 0..GuitarTheory.MAX_FRET) {
                val left = fretEdges[f] - scrollX
                val right = fretEdges[f + 1] - scrollX
                if (right < 0f || left > w) continue
                val mastery = state.cellStats[FretCoord(s, f)]?.masteryScore ?: continue
                val heatColor = heatmapColorForMastery(mastery)
                drawRoundRect(
                    color = heatColor,
                    topLeft = Offset(left + 3f, topY + 3f),
                    size = Size((right - left - 6f).coerceAtLeast(2f), (laneHeight - 6f).coerceAtLeast(2f)),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                )
            }
        }
    }

    // 6. Mother-of-Pearl Fret Inlays (3, 5, 7, 9, 15 single; 12 double)
    val inlayRadius = (laneHeight * 0.22f).coerceIn(5.dp.toPx(), 10.dp.toPx())
    for (f in 1..GuitarTheory.MAX_FRET) {
        if (f !in SINGLE_INLAY_FRETS && f != DOUBLE_INLAY_FRET) continue
        val left = fretEdges[f] - scrollX
        val right = fretEdges[f + 1] - scrollX
        if (right < -inlayRadius || left > w + inlayRadius) continue
        val cx = (left + right) * 0.5f

        if (f == DOUBLE_INLAY_FRET) {
            drawPearlInlay(Offset(cx, laneHeight * 1.5f), inlayRadius)
            drawPearlInlay(Offset(cx, laneHeight * 4.5f), inlayRadius)
        } else {
            drawPearlInlay(Offset(cx, h * 0.5f), inlayRadius)
        }
    }

    // 7. Silver Metallic Fret Wires (frets 1..15) with Subtle Right Drop Shadow
    val fretWireWidth = 3.2.dp.toPx()
    for (f in 1..GuitarTheory.MAX_FRET) {
        val x = fretEdges[f + 1] - scrollX
        if (x < -12f || x > w + 12f) continue

        // Right-side soft shadow on rosewood
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Black.copy(alpha = 0.52f), Color.Transparent),
                startX = x + fretWireWidth * 0.4f,
                endX = x + fretWireWidth * 0.4f + 5.dp.toPx()
            ),
            topLeft = Offset(x + fretWireWidth * 0.4f, 0f),
            size = Size(5.dp.toPx(), h)
        )

        // Metallic crown highlight
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(FretWireDark, FretWireBright, FretWireMid, FretWireDark),
                startX = x - fretWireWidth * 0.5f,
                endX = x + fretWireWidth * 0.5f
            ),
            topLeft = Offset(x - fretWireWidth * 0.5f, 0f),
            size = Size(fretWireWidth, h)
        )
    }

    // 8. Ivory Bone Nut at Fret 0 / Fret 1 Boundary (#F3EAD8)
    val nutWidth = 9.5.dp.toPx()
    if (nutX > -nutWidth && nutX < w + nutWidth) {
        // Right shadow of nut onto fret 1
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Black.copy(alpha = 0.58f), Color.Transparent),
                startX = nutX + nutWidth * 0.45f,
                endX = nutX + nutWidth * 0.45f + 7.dp.toPx()
            ),
            topLeft = Offset(nutX + nutWidth * 0.45f, 0f),
            size = Size(7.dp.toPx(), h)
        )
        drawRoundRect(
            brush = Brush.horizontalGradient(
                colors = listOf(BoneNutShadow, BoneNutIvory, BoneNutIvory, BoneNutShadow),
                startX = nutX - nutWidth * 0.5f,
                endX = nutX + nutWidth * 0.5f
            ),
            topLeft = Offset(nutX - nutWidth * 0.5f, 0f),
            size = Size(nutWidth, h),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        )
    }

    // 9. Six Realistic Acoustic Steel Strings (Phosphor Bronze Wound 6/5/4 + Bright Steel 3/2/1)
    for (s in 0 until GuitarTheory.STRING_COUNT) {
        val visualRow = (GuitarTheory.STRING_COUNT - 1) - s
        val centerY = (visualRow + 0.5f) * laneHeight
        val isWound = s <= 2 // 6th (0), 5th (1), 4th (2) strings are phosphor bronze wound
        val thicknessDp = when (s) {
            0 -> 4.3f
            1 -> 3.6f
            2 -> 2.9f
            3 -> 2.1f
            4 -> 1.65f
            else -> 1.25f
        }
        val strokePx = thicknessDp.dp.toPx()

        val pluckElapsed = nowMs - state.stringPluckTimesMs[s]
        val isVibrating = state.stringPluckTimesMs[s] > 0L && pluckElapsed in 0..VIBRATION_DURATION_MS
        val vibrateStartX = if (isVibrating) {
            val f = state.stringPluckFrets[s].coerceIn(0, GuitarTheory.MAX_FRET)
            val cx = ((fretEdges[f] + fretEdges[f + 1]) * 0.5f) - scrollX
            cx.coerceIn(0f, w)
        } else {
            0f
        }

        // String drop shadow on rosewood
        drawLine(
            color = Color.Black.copy(alpha = 0.42f),
            start = Offset(0f, centerY + strokePx * 0.7f + 1.5f),
            end = Offset(w, centerY + strokePx * 0.7f + 1.5f),
            strokeWidth = strokePx * 0.9f
        )

        if (isVibrating) {
            val t = pluckElapsed.toFloat()
            val decay = exp(-t / 72.0).toFloat()
            val oscFreq = 0.085f + s * 0.018f
            val maxAmp = (3.4f - s * 0.25f).dp.toPx() * decay
            val phase = sin((t * oscFreq * PI).toDouble()).toFloat()
            val disp = maxAmp * phase

            // Static segment left of pressed fret
            if (vibrateStartX > 0f) {
                drawAcousticStringSegment(
                    startX = 0f,
                    endX = vibrateStartX,
                    y = centerY,
                    strokePx = strokePx,
                    isWound = isWound,
                    scrollX = scrollX
                )
            }

            // Vibrating sounding segment right of pressed fret (damped transverse wave + glow)
            val span = (w - vibrateStartX).coerceAtLeast(1f)
            val midX = vibrateStartX + span * 0.5f
            val vibPath = Path().apply {
                moveTo(vibrateStartX, centerY)
                quadraticTo(midX, centerY + disp, w, centerY)
            }
            val glowColor = if (isWound) PhosphorBronzeHighlight else PlainSteelHighlight
            drawPath(
                path = vibPath,
                color = glowColor.copy(alpha = (0.42f * decay).coerceIn(0f, 0.42f)),
                style = Stroke(width = strokePx + 4.dp.toPx() * decay, cap = StrokeCap.Round)
            )
            drawPath(
                path = vibPath,
                color = if (isWound) PhosphorBronzeCore else PlainSteelCore,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            drawPath(
                path = vibPath,
                color = glowColor.copy(alpha = 0.75f),
                style = Stroke(width = (strokePx * 0.34f).coerceAtLeast(1f), cap = StrokeCap.Round)
            )
        } else {
            drawAcousticStringSegment(
                startX = 0f,
                endX = w,
                y = centerY,
                strokePx = strokePx,
                isWound = isWound,
                scrollX = scrollX
            )
        }

        // Subtle open-string pitch label at left margin when fret 0 is visible
        val openLeft = fretEdges[0] - scrollX
        if (openLeft > -24f && openLeft < 20f) {
            drawContext.canvas.nativeCanvas.drawText(
                GuitarTheory.OPEN_STRING_NAMES[s],
                (openLeft + 6.dp.toPx()).coerceAtLeast(4.dp.toPx()),
                centerY - strokePx * 0.5f - 4.dp.toPx(),
                paints.stringBadge
            )
        }
    }

    // 10. Active Press Subtle Glow Halo
    val pressCoord = state.lastPressedCoord
    val pressElapsed = nowMs - state.lastPressedTimeMs
    if (pressCoord != null && state.lastPressedTimeMs > 0L && pressElapsed in 0..PRESS_GLOW_DURATION_MS) {
        val alpha = (1f - pressElapsed.toFloat() / PRESS_GLOW_DURATION_MS.toFloat()).coerceIn(0f, 1f)
        val center = coordToScreenCenter(pressCoord, fretEdges, scrollX, laneHeight)
        if (center.x in -60f..(w + 60f)) {
            val haloR = laneHeight * 0.56f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ActivePressWhite.copy(alpha = 0.48f * alpha),
                        TonicAmberGlow.copy(alpha = 0.22f * alpha),
                        Color.Transparent
                    ),
                    center = center,
                    radius = haloR
                ),
                radius = haloR,
                center = center
            )
        }
    }

    // 11. Mode-Specific High-Contrast Glowing Note Markers
    val markerRadius = (laneHeight * 0.34f).coerceIn(11.dp.toPx(), 17.5.dp.toPx())

    when (state.mode) {
        TrainingMode.EXPLORE -> {
            for ((coord, finger) in state.activePositionNotes) {
                val center = coordToScreenCenter(coord, fretEdges, scrollX, laneHeight)
                if (center.x < -markerRadius * 2f || center.x > w + markerRadius * 2f) continue

                val noteInfo = GuitarTheory.noteInfoFor(coord, state.rootOffset)
                val isChordTone = GuitarTheory.isChordTone(noteInfo.pitchClass, state.chordOverlay, state.rootOffset)
                val isChordRoot = state.chordOverlay != ChordOverlay.NONE &&
                    ((noteInfo.pitchClass - state.rootOffset + 12) % 12) == state.chordOverlay.relativePitchClasses.first()
                val isPlayingNow = state.playbackHighlightCoord == coord
                val isRecentlyPressed = state.lastPressedCoord == coord &&
                    (nowMs - state.lastPressedTimeMs) in 0..420L

                val markerContent = when (state.labelMode) {
                    LabelMode.NOTE_NAME ->
                        MarkerContent.NoteWithOctave(noteInfo.noteName, noteInfo.octave)
                    LabelMode.JIANPU ->
                        MarkerContent.JianpuWithDots(noteInfo.jianpu, noteInfo.jianpuOctaveShift)
                    LabelMode.BOTH ->
                        MarkerContent.DualNoteAndJianpu(
                            letter = noteInfo.noteName,
                            octave = noteInfo.octave,
                            jianpu = noteInfo.jianpu,
                            octaveShift = noteInfo.jianpuOctaveShift
                        )
                    LabelMode.FINGER ->
                        MarkerContent.Plain(if (finger == 0) "空" else finger.toString())
                }

                drawNoteMarker(
                    center = center,
                    radius = if (isPlayingNow || isRecentlyPressed) markerRadius * 1.14f else markerRadius,
                    fillColor = when {
                        noteInfo.isTonic -> TonicAmberGold
                        noteInfo.isDiatonic -> ScaleKleinBlue
                        else -> Color(0xFF334155)
                    },
                    glowColor = when {
                        isPlayingNow -> ActivePressWhite
                        noteInfo.isTonic -> TonicAmberGlow
                        else -> ScaleSkyBlue
                    },
                    useDarkText = noteInfo.isTonic,
                    content = markerContent,
                    chordRingColor = when {
                        isChordRoot -> ChordRingGold
                        isChordTone -> ChordRingCyan
                        else -> null
                    },
                    pulseBoost = isPlayingNow || isRecentlyPressed,
                    paints = paints
                )
            }
        }

        TrainingMode.NOTE_ID -> {
            // Show subtle faint dots for locked scale shape, bright glowing mystery target on quizTargetCoord
            val target = state.quizTargetCoord
            if (target != null) {
                val center = coordToScreenCenter(target, fretEdges, scrollX, laneHeight)
                if (center.x in -markerRadius * 2f..(w + markerRadius * 2f)) {
                    val isWrong = state.wrongFlashCoord == target
                    val isRevealed = target in state.revealedCorrectCoords
                    val noteInfo = GuitarTheory.noteInfoFor(target, state.rootOffset)
                    val markerContent = if (isRevealed || isWrong) {
                        MarkerContent.DualNoteAndJianpu(
                            letter = noteInfo.noteName,
                            octave = noteInfo.octave,
                            jianpu = noteInfo.jianpu,
                            octaveShift = noteInfo.jianpuOctaveShift
                        )
                    } else {
                        MarkerContent.Plain("?")
                    }
                    drawNoteMarker(
                        center = center,
                        radius = markerRadius * 1.18f,
                        fillColor = when {
                            isWrong -> FeedbackCoralRed
                            isRevealed -> MasteryEmerald
                            else -> TonicAmberGold
                        },
                        glowColor = when {
                            isWrong -> FeedbackCoralRed
                            isRevealed -> MasteryEmerald
                            else -> TonicAmberGlow
                        },
                        useDarkText = !isWrong && !isRevealed,
                        content = markerContent,
                        chordRingColor = ActivePressWhite.copy(alpha = 0.85f),
                        pulseBoost = true,
                        paints = paints
                    )
                }
            }
        }

        TrainingMode.FIND_POSITION, TrainingMode.EAR_TRAINING -> {
            // Unison dashed rings on other strings (Global Find Position tolerance feedback)
            for (ghost in state.unisonGhostCoords) {
                val center = coordToScreenCenter(ghost, fretEdges, scrollX, laneHeight)
                if (center.x < -markerRadius * 2f || center.x > w + markerRadius * 2f) continue
                val noteInfo = GuitarTheory.noteInfoFor(ghost, state.rootOffset)
                drawCircle(
                    color = MasteryEmerald.copy(alpha = 0.20f),
                    radius = markerRadius * 1.05f,
                    center = center
                )
                drawCircle(
                    color = ChordRingGold,
                    radius = markerRadius * 1.12f,
                    center = center,
                    style = Stroke(
                        width = 2.4.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                    )
                )
                drawMarkerContent(
                    center = center,
                    content = MarkerContent.DualNoteAndJianpu(
                        letter = noteInfo.noteName,
                        octave = noteInfo.octave,
                        jianpu = noteInfo.jianpu,
                        octaveShift = noteInfo.jianpuOctaveShift
                    ),
                    useDarkText = false,
                    paints = paints
                )
            }

            // Revealed correct coordinates (emerald on right answer, or gold on actual octave/correct reveal)
            for (correctCoord in state.revealedCorrectCoords) {
                val center = coordToScreenCenter(correctCoord, fretEdges, scrollX, laneHeight)
                if (center.x < -markerRadius * 2f || center.x > w + markerRadius * 2f) continue
                val noteInfo = GuitarTheory.noteInfoFor(correctCoord, state.rootOffset)
                val isActualTargetHint = state.wrongFlashCoord != null ||
                    (state.mode == TrainingMode.EAR_TRAINING && correctCoord == state.quizTargetCoord && state.revealedCorrectCoords.size > 1)
                val fill = if (isActualTargetHint) TonicAmberGold else MasteryEmerald
                drawNoteMarker(
                    center = center,
                    radius = markerRadius * 1.12f,
                    fillColor = fill,
                    glowColor = fill,
                    useDarkText = isActualTargetHint,
                    content = MarkerContent.DualNoteAndJianpu(
                        letter = noteInfo.noteName,
                        octave = noteInfo.octave,
                        jianpu = noteInfo.jianpu,
                        octaveShift = noteInfo.jianpuOctaveShift
                    ),
                    chordRingColor = ActivePressWhite.copy(alpha = 0.8f),
                    pulseBoost = true,
                    paints = paints
                )
            }

            // Wrong tap flash in Coral Red (#F43F5E)
            val wrong = state.wrongFlashCoord
            if (wrong != null) {
                val center = coordToScreenCenter(wrong, fretEdges, scrollX, laneHeight)
                if (center.x in -markerRadius * 2f..(w + markerRadius * 2f)) {
                    val noteInfo = GuitarTheory.noteInfoFor(wrong, state.rootOffset)
                    drawNoteMarker(
                        center = center,
                        radius = markerRadius * 1.10f,
                        fillColor = FeedbackCoralRed,
                        glowColor = FeedbackCoralRed,
                        useDarkText = false,
                        content = MarkerContent.DualNoteAndJianpu(
                            letter = noteInfo.noteName,
                            octave = noteInfo.octave,
                            jianpu = noteInfo.jianpu,
                            octaveShift = noteInfo.jianpuOctaveShift
                        ),
                        chordRingColor = null,
                        pulseBoost = true,
                        paints = paints
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawPearlInlay(center: Offset, radius: Float) {
    drawCircle(
        color = Color.Black.copy(alpha = 0.35f),
        radius = radius + 1.2f,
        center = Offset(center.x + 1f, center.y + 1f)
    )
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color.White, InlayPearlCore, InlayPearlRim),
            center = Offset(center.x - radius * 0.25f, center.y - radius * 0.25f),
            radius = radius * 1.25f
        ),
        radius = radius,
        center = center
    )
}

private fun DrawScope.drawAcousticStringSegment(
    startX: Float,
    endX: Float,
    y: Float,
    strokePx: Float,
    isWound: Boolean,
    scrollX: Float
) {
    val coreColor = if (isWound) PhosphorBronzeCore else PlainSteelCore
    val hiColor = if (isWound) PhosphorBronzeHighlight else PlainSteelHighlight
    val shColor = if (isWound) PhosphorBronzeShadow else PlainSteelShadow

    // Base metallic cylindrical body
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(shColor, hiColor, coreColor, shColor),
            startY = y - strokePx * 0.5f,
            endY = y + strokePx * 0.5f
        ),
        topLeft = Offset(startX, y - strokePx * 0.5f),
        size = Size((endX - startX).coerceAtLeast(0f), strokePx)
    )

    // Subtle wound-coil texture for 6/5/4 phosphor bronze strings
    if (isWound) {
        val pitch = 4.2.dp.toPx()
        val firstCoil = startX - ((startX + scrollX) % pitch)
        var x = firstCoil
        while (x < endX) {
            if (x >= startX) {
                drawLine(
                    color = PhosphorBronzeShadow.copy(alpha = 0.36f),
                    start = Offset(x, y - strokePx * 0.45f),
                    end = Offset(x + 1.2f, y + strokePx * 0.45f),
                    strokeWidth = 1.0f
                )
            }
            x += pitch
        }
    }
}

private fun DrawScope.drawNoteMarker(
    center: Offset,
    radius: Float,
    fillColor: Color,
    glowColor: Color,
    useDarkText: Boolean,
    content: MarkerContent,
    chordRingColor: Color?,
    pulseBoost: Boolean,
    paints: FretboardPaints
) {
    // Soft outer luminescence on dark rosewood
    val glowRadius = radius * (if (pulseBoost) 1.75f else 1.42f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                glowColor.copy(alpha = if (pulseBoost) 0.58f else 0.34f),
                Color.Transparent
            ),
            center = center,
            radius = glowRadius
        ),
        radius = glowRadius,
        center = center
    )

    // Prominent outer halo ring for chord tones
    if (chordRingColor != null) {
        drawCircle(
            color = chordRingColor,
            radius = radius + 3.2.dp.toPx(),
            center = center,
            style = Stroke(width = 2.4.dp.toPx())
        )
    }

    // Crisp drop shadow + glossy solid badge
    drawCircle(
        color = Color.Black.copy(alpha = 0.45f),
        radius = radius,
        center = Offset(center.x, center.y + 1.8f)
    )
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                fillColor.copy(alpha = 1f),
                fillColor.copy(alpha = 0.94f)
            ),
            center = Offset(center.x - radius * 0.2f, center.y - radius * 0.25f),
            radius = radius * 1.2f
        ),
        radius = radius,
        center = center
    )

    // Subtle specular rim
    drawCircle(
        color = Color.White.copy(alpha = if (useDarkText) 0.45f else 0.28f),
        radius = radius - 0.8f,
        center = center,
        style = Stroke(width = 1.1.dp.toPx())
    )

    drawMarkerContent(center, content, useDarkText, paints)
}

/**
 * Draws marker typography with zero visual confusion between scientific octaves (e.g. G₃)
 * and Chinese Jianpu scale numbers (e.g. 5 with octave dot above/below).
 */
private fun DrawScope.drawMarkerContent(
    center: Offset,
    content: MarkerContent,
    useDarkText: Boolean,
    paints: FretboardPaints
) {
    val canvas = drawContext.canvas.nativeCanvas
    when (content) {
        is MarkerContent.Plain -> {
            val paint = if (useDarkText) paints.primaryDark else paints.primaryLight
            val baselineOffset = -(paint.descent() + paint.ascent()) * 0.5f
            canvas.drawText(content.text, center.x, center.y + baselineOffset, paint)
        }

        is MarkerContent.NoteWithOctave -> {
            val letterPaint = if (useDarkText) paints.primaryDark else paints.primaryLight
            val subPaint = if (useDarkText) paints.primarySubDark else paints.primarySubLight
            val octText = content.octave.toString()
            val letterW = letterPaint.measureText(content.letter)
            val subW = subPaint.measureText(octText)
            val totalW = letterW + subW + 0.5.dp.toPx()
            val startX = center.x - totalW * 0.5f
            val baseOffset = -(letterPaint.descent() + letterPaint.ascent()) * 0.5f

            val savedAlign = letterPaint.textAlign
            letterPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(content.letter, startX, center.y + baseOffset, letterPaint)
            letterPaint.textAlign = savedAlign

            // Lowered small subscript octave digit clearly attached to the note letter
            canvas.drawText(
                octText,
                startX + letterW + 0.5.dp.toPx(),
                center.y + baseOffset + 2.2.dp.toPx(),
                subPaint
            )
        }

        is MarkerContent.JianpuWithDots -> {
            val paint = if (useDarkText) paints.primaryDark else paints.primaryLight
            val dotColor = if (useDarkText) TonicTextDark else Color.White
            val baselineOffset = -(paint.descent() + paint.ascent()) * 0.5f
            val digitCenterY = when {
                content.octaveShift > 0 -> center.y + 1.2.dp.toPx()
                content.octaveShift <= -2 -> center.y - 2.0.dp.toPx()
                content.octaveShift == -1 -> center.y - 1.2.dp.toPx()
                else -> center.y
            }
            canvas.drawText(content.jianpu, center.x, digitCenterY + baselineOffset, paint)
            drawJianpuOctaveDots(
                centerX = center.x,
                digitCenterY = digitCenterY,
                octaveShift = content.octaveShift,
                dotRadius = 1.55.dp.toPx(),
                verticalOffset = 7.4.dp.toPx(),
                dotColor = dotColor,
                compact = false
            )
        }

        is MarkerContent.DualNoteAndJianpu -> {
            // Top line: Note letter + small subscript octave (e.g. G₃)
            val topPaint = if (useDarkText) paints.dualTopDark else paints.dualTopLight
            val subPaint = if (useDarkText) paints.dualSubDark else paints.dualSubLight
            val octText = content.octave.toString()
            val letterW = topPaint.measureText(content.letter)
            val subW = subPaint.measureText(octText)
            val totalTopW = letterW + subW + 0.4.dp.toPx()
            val topStartX = center.x - totalTopW * 0.5f
            val topCenterY = center.y - 5.2.dp.toPx()
            val topBase = -(topPaint.descent() + topPaint.ascent()) * 0.5f

            canvas.drawText(content.letter, topStartX, topCenterY + topBase, topPaint)
            canvas.drawText(
                octText,
                topStartX + letterW + 0.4.dp.toPx(),
                topCenterY + topBase + 1.6.dp.toPx(),
                subPaint
            )

            // Bottom line: Contrasting monospace Jianpu + compact octave dot(s)
            val botPaint = if (useDarkText) paints.dualBottomDark else paints.dualBottomLight
            val botDotColor = if (useDarkText) Color(0xFF451A03) else Color(0xFFBAE6FD)
            val botCenterY = center.y + 5.2.dp.toPx()
            val botBase = -(botPaint.descent() + botPaint.ascent()) * 0.5f
            canvas.drawText(content.jianpu, center.x, botCenterY + botBase, botPaint)

            drawJianpuOctaveDots(
                centerX = center.x,
                digitCenterY = botCenterY,
                octaveShift = content.octaveShift,
                dotRadius = 1.15.dp.toPx(),
                verticalOffset = 5.4.dp.toPx(),
                dotColor = botDotColor,
                compact = true
            )
        }
    }
}

private fun DrawScope.drawJianpuOctaveDots(
    centerX: Float,
    digitCenterY: Float,
    octaveShift: Int,
    dotRadius: Float,
    verticalOffset: Float,
    dotColor: Color,
    compact: Boolean
) {
    when {
        octaveShift > 0 -> {
            // High octave dot above the Jianpu digit
            val y = if (compact) digitCenterY - verticalOffset + 0.4.dp.toPx() else digitCenterY - verticalOffset
            drawCircle(color = dotColor, radius = dotRadius, center = Offset(centerX, y))
        }
        octaveShift == -1 -> {
            // Low octave single dot below
            drawCircle(color = dotColor, radius = dotRadius, center = Offset(centerX, digitCenterY + verticalOffset))
        }
        octaveShift <= -2 -> {
            // Double-low octave (E2..B2): two dots below (compact side-by-side in dual mode, stacked in single mode)
            if (compact) {
                val dx = dotRadius * 1.9f
                val y = digitCenterY + verticalOffset
                drawCircle(color = dotColor, radius = dotRadius, center = Offset(centerX - dx, y))
                drawCircle(color = dotColor, radius = dotRadius, center = Offset(centerX + dx, y))
            } else {
                val y1 = digitCenterY + verticalOffset - 0.6.dp.toPx()
                val y2 = y1 + dotRadius * 2.5f
                drawCircle(color = dotColor, radius = dotRadius, center = Offset(centerX, y1))
                drawCircle(color = dotColor, radius = dotRadius, center = Offset(centerX, y2))
            }
        }
    }
}

private fun coordToScreenCenter(
    coord: FretCoord,
    fretEdges: FloatArray,
    scrollX: Float,
    laneHeight: Float
): Offset {
    val visualRow = (GuitarTheory.STRING_COUNT - 1) - coord.stringIndex
    val cx = ((fretEdges[coord.fret] + fretEdges[coord.fret + 1]) * 0.5f) - scrollX
    val cy = (visualRow + 0.5f) * laneHeight
    return Offset(cx, cy)
}

private fun heatmapColorForMastery(mastery: Float): Color {
    return when {
        mastery < 0.45f -> FeedbackCoralRed.copy(alpha = 0.46f)
        mastery < 0.72f -> TonicAmberGold.copy(alpha = 0.34f)
        mastery < 0.86f -> ScaleKleinBlue.copy(alpha = 0.36f)
        else -> MasteryEmerald.copy(alpha = 0.38f)
    }
}
