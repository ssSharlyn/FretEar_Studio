package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.audio.AudioSourceMode
import com.example.model.ChordOverlay
import com.example.model.FretboardPosition
import com.example.model.GuitarTheory
import com.example.model.LabelMode
import com.example.model.ScaleMode
import com.example.model.TrainingMode
import com.example.ui.theme.FeedbackCoralRed
import com.example.ui.theme.MasteryEmerald
import com.example.ui.theme.ScaleKleinBlue
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCharcoal
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.TonicAmberGold
import com.example.ui.theme.TonicTextDark
import com.example.viewmodel.FeedbackKind
import com.example.viewmodel.FretEarUiState

/**
 * Compact Top Control Bar (<= 44dp height, #111827 charcoal).
 * Holds Mode Switcher, Position Lock dropdown, Scale Mode toggle, Label Mode toggle, Heatmap toggle, and Stats trigger.
 */
@Composable
fun TopStudioControlBar(
    state: FretEarUiState,
    onSelectMode: (TrainingMode) -> Unit,
    onSelectPosition: (FretboardPosition) -> Unit,
    onToggleScaleMode: () -> Unit,
    onCycleLabelMode: () -> Unit,
    onToggleHeatmap: () -> Unit,
    onOpenStats: () -> Unit,
    modifier: Modifier = Modifier
) {
    var positionMenuExpanded by remember { mutableStateOf(false) }

    Surface(
        color = StudioCharcoal,
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp)
            .testTag("top_control_bar")
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Brand micro-tag
                Text(
                    text = "FretEar",
                    style = MaterialTheme.typography.titleSmall.copy(
                        color = TonicAmberGold,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.4.sp
                    ),
                    maxLines = 1
                )

                // 1. Mode Switcher (4 segmented pills)
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF0B1120))
                        .border(1.dp, StudioBorder, RoundedCornerShape(8.dp))
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TrainingMode.entries.forEach { mode ->
                        val selected = state.mode == mode
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (selected) TonicAmberGold else Color.Transparent)
                                .clickable { onSelectMode(mode) }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                                .testTag("mode_tab_${mode.name.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    color = if (selected) TonicTextDark else StudioTextSecondary,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                ),
                                maxLines = 1
                            )
                        }
                    }
                }

                // 2. Position Lock Selector
                Box {
                    StudioActionPill(
                        text = state.position.shortLabel,
                        icon = Icons.Rounded.Lock,
                        active = state.position != FretboardPosition.FULL,
                        activeColor = ScaleKleinBlue,
                        onClick = { positionMenuExpanded = true },
                        testTag = "position_lock_button"
                    )
                    DropdownMenu(
                        expanded = positionMenuExpanded,
                        onDismissRequest = { positionMenuExpanded = false },
                        modifier = Modifier.background(StudioSurfaceElevated)
                    ) {
                        FretboardPosition.entries.forEach { pos ->
                            val isSelected = pos == state.position
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = pos.fullLabel,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            color = if (isSelected) TonicAmberGold else StudioTextPrimary,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                        )
                                    )
                                },
                                onClick = {
                                    positionMenuExpanded = false
                                    onSelectPosition(pos)
                                }
                            )
                        }
                    }
                }

                // 3. Scale Mode Toggle (Natural Major / 12-TET Chromatic)
                StudioActionPill(
                    text = state.scaleMode.label,
                    icon = Icons.Rounded.Tune,
                    active = state.scaleMode == ScaleMode.CHROMATIC,
                    activeColor = Color(0xFF7C3AED),
                    onClick = onToggleScaleMode,
                    testTag = "scale_mode_toggle"
                )

                // 4. Label Mode Toggle (音名 / 简谱 / 双显 / 指法1-4)
                StudioActionPill(
                    text = state.labelMode.label,
                    icon = Icons.Rounded.MusicNote,
                    active = false,
                    onClick = onCycleLabelMode,
                    testTag = "label_mode_toggle"
                )

                // 5. Mastery Heatmap Toggle
                StudioActionPill(
                    text = stringResource(R.string.heatmap_label),
                    icon = Icons.Rounded.Thermostat,
                    active = state.heatmapEnabled,
                    activeColor = FeedbackCoralRed,
                    onClick = onToggleHeatmap,
                    testTag = "heatmap_toggle"
                )

                // 6. Stats & Reset Button
                StudioActionPill(
                    text = if (state.bestCombo > 0) "最佳${state.bestCombo}" else "统计",
                    icon = Icons.Rounded.BarChart,
                    active = false,
                    onClick = onOpenStats,
                    testTag = "stats_dialog_button"
                )
            }
            HorizontalDivider(thickness = 1.dp, color = StudioBorder)
        }
    }
}

/**
 * Compact Dynamic Bottom Control / Answer Bar (<= 56dp height, #111827 charcoal).
 */
@Composable
fun BottomStudioControlBar(
    state: FretEarUiState,
    onSelectPosition: (FretboardPosition) -> Unit,
    onSelectChord: (ChordOverlay) -> Unit,
    onToggleScalePlay: () -> Unit,
    onCycleBpm: () -> Unit,
    onSubmitNoteId: (Int) -> Unit,
    onNextQuestion: () -> Unit,
    onToggleFindScope: () -> Unit,
    onToggleEarRef: () -> Unit,
    onToggleEarOctave: () -> Unit,
    onReplayReference: () -> Unit,
    onReplayTarget: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = StudioCharcoal,
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .testTag("bottom_control_bar")
    ) {
        Column {
            HorizontalDivider(thickness = 1.dp, color = StudioBorder)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                when (state.mode) {
                    TrainingMode.EXPLORE -> ExploreBottomContent(
                        state = state,
                        onSelectPosition = onSelectPosition,
                        onSelectChord = onSelectChord,
                        onToggleScalePlay = onToggleScalePlay,
                        onCycleBpm = onCycleBpm
                    )

                    TrainingMode.NOTE_ID -> NoteIdBottomContent(
                        state = state,
                        onSubmitPitchClass = onSubmitNoteId,
                        onNextQuestion = onNextQuestion
                    )

                    TrainingMode.FIND_POSITION -> FindPositionBottomContent(
                        state = state,
                        onToggleFindScope = onToggleFindScope,
                        onReplayTarget = onReplayTarget,
                        onNextQuestion = onNextQuestion
                    )

                    TrainingMode.EAR_TRAINING -> EarTrainingBottomContent(
                        state = state,
                        onToggleEarRef = onToggleEarRef,
                        onToggleEarOctave = onToggleEarOctave,
                        onReplayReference = onReplayReference,
                        onReplayTarget = onReplayTarget,
                        onNextQuestion = onNextQuestion
                    )
                }
            }
        }
    }
}

@Composable
private fun ExploreBottomContent(
    state: FretEarUiState,
    onSelectPosition: (FretboardPosition) -> Unit,
    onSelectChord: (ChordOverlay) -> Unit,
    onToggleScalePlay: () -> Unit,
    onCycleBpm: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Live Note Readout Chip
        val noteReadout = state.lastPluckedNote?.let { n ->
            val coord = state.lastPluckedCoord
            if (coord != null) {
                "${coord.stringNumber}弦${coord.fret}品 · ${n.noteNameWithOctave} · ${n.jianpu} (${n.solfege})"
            } else {
                "${n.noteNameWithOctave} · ${n.jianpu} (${n.solfege})"
            }
        } ?: stringResource(R.string.tap_fret_hint)

        Surface(
            shape = RoundedCornerShape(8.dp),
            color = Color(0xFF0B1120),
            border = BorderStroke(
                1.dp,
                if (state.lastPluckedNote?.isTonic == true) TonicAmberGold else StudioBorder
            )
        ) {
            Text(
                text = noteReadout,
                style = MaterialTheme.typography.labelMedium.copy(
                    color = if (state.lastPluckedNote?.isTonic == true) TonicAmberGold else StudioTextPrimary,
                    fontWeight = FontWeight.Bold
                ),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                maxLines = 1
            )
        }

        // Quick CAGED Position Capsules (smoothly scroll neck on tap)
        FretboardPosition.entries.forEach { pos ->
            val selected = state.position == pos
            StudioCapsuleChip(
                text = pos.shortLabel,
                selected = selected,
                selectedContainer = TonicAmberGold,
                selectedContent = TonicTextDark,
                onClick = { onSelectPosition(pos) },
                testTag = "pos_capsule_${pos.name.lowercase()}"
            )
        }

        VerticalBarDivider()

        // Chord Tone Overlays (C / Am / F / G)
        ChordOverlay.entries.forEach { chord ->
            val selected = state.chordOverlay == chord
            StudioCapsuleChip(
                text = if (chord == ChordOverlay.NONE) "原位" else chord.shortLabel,
                selected = selected,
                selectedContainer = ScaleKleinBlue,
                selectedContent = Color.White,
                onClick = { onSelectChord(chord) },
                testTag = "chord_chip_${chord.name.lowercase()}"
            )
        }

        VerticalBarDivider()

        // Scale Auto-Play Button + BPM selector
        StudioActionPill(
            text = if (state.isScalePlaying) stringResource(R.string.scale_pause) else stringResource(R.string.scale_play),
            icon = if (state.isScalePlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            active = state.isScalePlaying,
            activeColor = MasteryEmerald,
            onClick = onToggleScalePlay,
            testTag = "scale_autoplay_button"
        )

        StudioActionPill(
            text = "${state.bpm.bpm} BPM",
            icon = Icons.Rounded.Speed,
            active = false,
            onClick = onCycleBpm,
            testTag = "bpm_cycle_button"
        )
    }
}

@Composable
private fun NoteIdBottomContent(
    state: FretEarUiState,
    onSubmitPitchClass: (Int) -> Unit,
    onNextQuestion: () -> Unit
) {
    val choices = remember(state.scaleMode, state.rootOffset) {
        GuitarTheory.getAnswerPitchClasses(state.scaleMode, state.rootOffset)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Combo + Feedback Status Pill
        QuizStatusChip(
            combo = state.combo,
            text = state.feedbackText.ifBlank { state.quizPromptText },
            kind = state.feedbackKind,
            modifier = Modifier.widthIn(min = 135.dp, max = 240.dp)
        )

        // Pitch-Class Answer Buttons (7 diatonic or 12 chromatic)
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            choices.forEach { pc ->
                val info = GuitarTheory.noteInfoForPitchClass(pc, state.rootOffset)
                val btnText = when (state.labelMode) {
                    LabelMode.JIANPU -> info.jianpu
                    LabelMode.NOTE_NAME, LabelMode.FINGER -> info.noteName
                    LabelMode.BOTH -> "${info.noteName}/${info.jianpu}"
                }
                val isSharp = !info.isDiatonic
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isSharp) Color(0xFF1E293B) else Color(0xFF0F172A),
                    border = BorderStroke(
                        1.dp,
                        if (info.isTonic) TonicAmberGold.copy(alpha = 0.7f) else StudioBorder
                    ),
                    modifier = Modifier
                        .height(38.dp)
                        .widthIn(min = if (choices.size > 7) 42.dp else 54.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !state.isAwaitingNext) { onSubmitPitchClass(pc) }
                        .testTag("note_answer_$pc")
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    ) {
                        Text(
                            text = btnText,
                            style = MaterialTheme.typography.labelLarge.copy(
                                color = if (info.isTonic) TonicAmberGold else StudioTextPrimary,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1
                        )
                    }
                }
            }
        }

        if (state.isAwaitingNext) {
            StudioActionPill(
                text = stringResource(R.string.next_question),
                icon = Icons.AutoMirrored.Rounded.ArrowForward,
                active = true,
                activeColor = TonicAmberGold,
                onClick = onNextQuestion,
                testTag = "quiz_next_button"
            )
        }
    }
}

@Composable
private fun FindPositionBottomContent(
    state: FretEarUiState,
    onToggleFindScope: () -> Unit,
    onReplayTarget: () -> Unit,
    onNextQuestion: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StudioActionPill(
            text = state.findScope.label,
            icon = Icons.Rounded.GraphicEq,
            active = true,
            activeColor = ScaleKleinBlue,
            onClick = onToggleFindScope,
            testTag = "find_scope_toggle"
        )

        QuizStatusChip(
            combo = state.combo,
            text = state.feedbackText.ifBlank { state.quizPromptText },
            kind = state.feedbackKind,
            modifier = Modifier.widthIn(min = 210.dp)
        )

        StudioActionPill(
            text = stringResource(R.string.replay_target),
            icon = Icons.AutoMirrored.Rounded.VolumeUp,
            active = false,
            onClick = onReplayTarget,
            testTag = "find_replay_button"
        )

        if (state.isAwaitingNext) {
            StudioActionPill(
                text = stringResource(R.string.next_question),
                icon = Icons.AutoMirrored.Rounded.ArrowForward,
                active = true,
                activeColor = TonicAmberGold,
                onClick = onNextQuestion,
                testTag = "find_next_button"
            )
        }
    }
}

@Composable
private fun EarTrainingBottomContent(
    state: FretEarUiState,
    onToggleEarRef: () -> Unit,
    onToggleEarOctave: () -> Unit,
    onReplayReference: () -> Unit,
    onReplayTarget: () -> Unit,
    onNextQuestion: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        StudioActionPill(
            text = stringResource(R.string.replay_reference),
            icon = Icons.Rounded.MusicNote,
            active = true,
            activeColor = ScaleKleinBlue,
            onClick = onReplayReference,
            testTag = "ear_replay_ref_button"
        )

        StudioActionPill(
            text = stringResource(R.string.replay_target),
            icon = Icons.Rounded.Hearing,
            active = true,
            activeColor = TonicAmberGold,
            onClick = onReplayTarget,
            testTag = "ear_replay_target_button"
        )

        StudioCapsuleChip(
            text = state.earRefMode.label,
            selected = false,
            selectedContainer = StudioSurfaceElevated,
            selectedContent = StudioTextPrimary,
            onClick = onToggleEarRef,
            testTag = "ear_ref_mode_toggle"
        )

        StudioCapsuleChip(
            text = if (state.earExactOctave) stringResource(R.string.ear_octave_exact) else stringResource(R.string.ear_octave_ignore),
            selected = state.earExactOctave,
            selectedContainer = Color(0xFF7C3AED),
            selectedContent = Color.White,
            onClick = onToggleEarOctave,
            testTag = "ear_octave_toggle"
        )

        QuizStatusChip(
            combo = state.combo,
            text = state.feedbackText.ifBlank { state.quizPromptText },
            kind = state.feedbackKind,
            modifier = Modifier.widthIn(min = 180.dp)
        )

        if (state.isAwaitingNext) {
            StudioActionPill(
                text = stringResource(R.string.next_question),
                icon = Icons.AutoMirrored.Rounded.ArrowForward,
                active = true,
                activeColor = MasteryEmerald,
                onClick = onNextQuestion,
                testTag = "ear_next_button"
            )
        }
    }
}

@Composable
private fun QuizStatusChip(
    combo: Int,
    text: String,
    kind: FeedbackKind,
    modifier: Modifier = Modifier
) {
    val bgColor = when (kind) {
        FeedbackKind.CORRECT -> MasteryEmerald.copy(alpha = 0.22f)
        FeedbackKind.WRONG -> FeedbackCoralRed.copy(alpha = 0.24f)
        FeedbackKind.NEUTRAL -> Color(0xFF0B1120)
    }
    val borderColor = when (kind) {
        FeedbackKind.CORRECT -> MasteryEmerald
        FeedbackKind.WRONG -> FeedbackCoralRed
        FeedbackKind.NEUTRAL -> StudioBorder
    }
    val textColor = when (kind) {
        FeedbackKind.CORRECT -> Color(0xFF6EE7B7)
        FeedbackKind.WRONG -> Color(0xFFFDA4AF)
        FeedbackKind.NEUTRAL -> StudioTextPrimary
    }

    Row(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (combo > 0) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(TonicAmberGold.copy(alpha = 0.18f))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.LocalFireDepartment,
                    contentDescription = null,
                    tint = TonicAmberGold,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = "x$combo",
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = TonicAmberGold,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge.copy(color = textColor),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StudioActionPill(
    text: String,
    icon: ImageVector,
    active: Boolean,
    activeColor: Color = TonicAmberGold,
    onClick: () -> Unit,
    testTag: String
) {
    val useDarkText = active && (activeColor == TonicAmberGold || activeColor == MasteryEmerald)
    val contentColor = when {
        useDarkText -> TonicTextDark
        active -> Color.White
        else -> StudioTextPrimary
    }

    Row(
        modifier = Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) activeColor else StudioSurfaceElevated)
            .border(1.dp, if (active) activeColor else StudioBorder, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge.copy(
                color = contentColor,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
            ),
            maxLines = 1
        )
    }
}

@Composable
private fun StudioCapsuleChip(
    text: String,
    selected: Boolean,
    selectedContainer: Color,
    selectedContent: Color,
    onClick: () -> Unit,
    testTag: String
) {
    Box(
        modifier = Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) selectedContainer else StudioSurfaceElevated)
            .border(
                width = 1.dp,
                color = if (selected) selectedContainer else StudioBorder,
                shape = RoundedCornerShape(16.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge.copy(
                color = if (selected) selectedContent else StudioTextPrimary,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            ),
            maxLines = 1
        )
    }
}

@Composable
private fun VerticalBarDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(22.dp)
            .background(StudioBorder)
    )
}

/**
 * Compact Mastery Statistics & Reset Confirmation Dialog.
 */
@Composable
fun StatsSummaryDialog(
    state: FretEarUiState,
    onDismiss: () -> Unit,
    onResetStats: () -> Unit
) {
    var showConfirmReset by remember { mutableStateOf(false) }

    val totalAttempts = remember(state.cellStats) { state.cellStats.values.sumOf { it.attempts } }
    val totalCorrect = remember(state.cellStats) { state.cellStats.values.sumOf { it.correct } }
    val totalTimeMs = remember(state.cellStats) { state.cellStats.values.sumOf { it.totalResponseMs } }
    val accuracyPct = if (totalAttempts == 0) 0 else ((totalCorrect * 100f) / totalAttempts).toInt()
    val avgSec = if (totalAttempts == 0) "—" else String.format("%.1fs", (totalTimeMs.toDouble() / totalAttempts) / 1000.0)

    val topWeakSpots = remember(state.cellStats) {
        state.cellStats.entries
            .filter { it.value.attempts > 0 && it.value.weight > 1.15f }
            .sortedByDescending { it.value.weight }
            .take(5)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioSurfaceElevated,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.BarChart, contentDescription = null, tint = TonicAmberGold)
                Text(
                    text = stringResource(R.string.stats_dialog_title),
                    style = MaterialTheme.typography.titleMedium.copy(color = StudioTextPrimary)
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatMetricBox(
                        label = stringResource(R.string.stats_total_attempts),
                        value = totalAttempts.toString(),
                        accent = StudioTextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    StatMetricBox(
                        label = stringResource(R.string.stats_accuracy),
                        value = if (totalAttempts == 0) "—" else "$accuracyPct%",
                        accent = MasteryEmerald,
                        modifier = Modifier.weight(1f)
                    )
                    StatMetricBox(
                        label = stringResource(R.string.stats_avg_time),
                        value = avgSec,
                        accent = ScaleKleinBlue,
                        modifier = Modifier.weight(1f)
                    )
                    StatMetricBox(
                        label = stringResource(R.string.best_combo_label),
                        value = state.bestCombo.toString(),
                        accent = TonicAmberGold,
                        modifier = Modifier.weight(1f)
                    )
                }

                // Weakest fret coordinates
                Text(
                    text = stringResource(R.string.stats_weak_spots),
                    style = MaterialTheme.typography.labelLarge.copy(color = StudioTextSecondary)
                )
                if (topWeakSpots.isEmpty()) {
                    Text(
                        text = stringResource(R.string.stats_no_weak_spots),
                        style = MaterialTheme.typography.bodySmall.copy(color = StudioTextSecondary)
                    )
                } else {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        topWeakSpots.forEach { (coord, stats) ->
                            val note = GuitarTheory.noteInfoFor(coord, state.rootOffset)
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = FeedbackCoralRed.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, FeedbackCoralRed.copy(alpha = 0.65f))
                            ) {
                                Text(
                                    text = "${coord.stringNumber}弦${coord.fret}品 ${note.noteNameWithOctave} (×${String.format("%.1f", stats.weight)})",
                                    style = MaterialTheme.typography.labelMedium.copy(color = Color(0xFFFDA4AF)),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                // Audio source transparency indicator
                Text(
                    text = when (state.audioSourceMode) {
                        AudioSourceMode.PER_STRING_SAMPLES ->
                            stringResource(R.string.stats_audio_source_per_string)
                        AudioSourceMode.SHARED_SAMPLES ->
                            stringResource(R.string.stats_audio_source_sample)
                        AudioSourceMode.PHYSICAL_SYNTH ->
                            stringResource(R.string.stats_audio_source_synth)
                    },
                    style = MaterialTheme.typography.bodySmall.copy(color = StudioTextSecondary)
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = { showConfirmReset = true },
                colors = ButtonDefaults.textButtonColors(contentColor = FeedbackCoralRed),
                modifier = Modifier.testTag("stats_reset_trigger")
            ) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.stats_reset_button))
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = TonicAmberGold),
                modifier = Modifier.testTag("stats_close_button")
            ) {
                Text(stringResource(R.string.stats_close_button))
            }
        }
    )

    if (showConfirmReset) {
        AlertDialog(
            onDismissRequest = { showConfirmReset = false },
            containerColor = StudioCharcoal,
            title = {
                Text(
                    text = stringResource(R.string.reset_confirm_title),
                    style = MaterialTheme.typography.titleMedium.copy(color = FeedbackCoralRed)
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.reset_confirm_body),
                    style = MaterialTheme.typography.bodyMedium.copy(color = StudioTextPrimary)
                )
            },
            dismissButton = {
                TextButton(
                    onClick = { showConfirmReset = false },
                    modifier = Modifier.testTag("reset_cancel_button")
                ) {
                    Text(stringResource(R.string.reset_confirm_cancel), color = StudioTextSecondary)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirmReset = false
                        onResetStats()
                    },
                    modifier = Modifier.testTag("reset_confirm_button")
                ) {
                    Text(
                        stringResource(R.string.reset_confirm_yes),
                        color = FeedbackCoralRed,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        )
    }
}

@Composable
private fun StatMetricBox(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(StudioCharcoal)
            .border(1.dp, StudioBorder, RoundedCornerShape(8.dp))
            .padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(color = accent, fontWeight = FontWeight.Bold)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(color = StudioTextSecondary),
            maxLines = 1
        )
    }
}
