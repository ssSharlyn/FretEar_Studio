package com.example.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.AudioSourceMode
import com.example.audio.GuitarAudioEngine
import com.example.data.CellStats
import com.example.data.FretStatsRepository
import com.example.data.UserPreferences
import com.example.model.BpmOption
import com.example.model.ChordOverlay
import com.example.model.EarReferenceMode
import com.example.model.FindScope
import com.example.model.FretCoord
import com.example.model.FretboardPosition
import com.example.model.GuitarTheory
import com.example.model.LabelMode
import com.example.model.NoteInfo
import com.example.model.ScaleMode
import com.example.model.TrainingMode
import com.example.ui.components.FretboardVisualState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

enum class FeedbackKind {
    NEUTRAL,
    CORRECT,
    WRONG
}

data class FretEarUiState(
    val mode: TrainingMode = TrainingMode.EXPLORE,
    val position: FretboardPosition = FretboardPosition.OPEN,
    val scaleMode: ScaleMode = ScaleMode.DIATONIC,
    val labelMode: LabelMode = LabelMode.BOTH,
    val chordOverlay: ChordOverlay = ChordOverlay.NONE,
    val heatmapEnabled: Boolean = false,
    val rootOffset: Int = 0, // Reserved for future transposition (0 = C Major)
    val bpm: BpmOption = BpmOption.BPM_80,
    val isScalePlaying: Boolean = false,
    val findScope: FindScope = FindScope.SPECIFIC_STRING,
    val earRefMode: EarReferenceMode = EarReferenceMode.C_CHORD_STRUM,
    val earExactOctave: Boolean = false,
    val isEarPlayingPrompt: Boolean = false,

    // Active position coordinate -> suggested left-hand finger map
    val activePositionNotes: Map<FretCoord, Int> = GuitarTheory.getActivePositionNotes(
        FretboardPosition.OPEN,
        ScaleMode.DIATONIC,
        0
    ),

    // Live Explore mode note inspector
    val lastPluckedCoord: FretCoord? = null,
    val lastPluckedNote: NoteInfo? = null,

    // Quiz state
    val quizTargetCoord: FretCoord? = null,
    val quizPromptText: String = "",
    val feedbackText: String = "",
    val feedbackKind: FeedbackKind = FeedbackKind.NEUTRAL,
    val isAwaitingNext: Boolean = false,
    val combo: Int = 0,
    val bestCombo: Int = 0,

    // Visual animations & highlights
    val playbackHighlightCoord: FretCoord? = null,
    val revealedCorrectCoords: Set<FretCoord> = emptySet(),
    val unisonGhostCoords: Set<FretCoord> = emptySet(),
    val wrongFlashCoord: FretCoord? = null,
    val lastPressedCoord: FretCoord? = null,
    val lastPressedTimeMs: Long = 0L,
    val stringPluckTimesMs: LongArray = LongArray(GuitarTheory.STRING_COUNT),
    val stringPluckFrets: IntArray = IntArray(GuitarTheory.STRING_COUNT),
    val scrollFocusFret: Float = 0f,
    val scrollTriggerToken: Int = 0,

    // Adaptive stats & metadata
    val cellStats: Map<FretCoord, CellStats> = emptyMap(),
    val audioSourceMode: AudioSourceMode = AudioSourceMode.PHYSICAL_SYNTH,
    val showStatsDialog: Boolean = false
) {
    fun toVisualState(): FretboardVisualState = FretboardVisualState(
        mode = mode,
        position = position,
        scaleMode = scaleMode,
        labelMode = labelMode,
        chordOverlay = chordOverlay,
        heatmapEnabled = heatmapEnabled,
        rootOffset = rootOffset,
        activePositionNotes = activePositionNotes,
        cellStats = cellStats,
        playbackHighlightCoord = playbackHighlightCoord,
        quizTargetCoord = quizTargetCoord,
        quizTargetStringIndex = if (mode == TrainingMode.FIND_POSITION && findScope == FindScope.SPECIFIC_STRING) {
            quizTargetCoord?.stringIndex
        } else {
            null
        },
        revealedCorrectCoords = revealedCorrectCoords,
        unisonGhostCoords = unisonGhostCoords,
        wrongFlashCoord = wrongFlashCoord,
        lastPressedCoord = lastPressedCoord,
        lastPressedTimeMs = lastPressedTimeMs,
        stringPluckTimesMs = stringPluckTimesMs,
        stringPluckFrets = stringPluckFrets,
        scrollFocusFret = scrollFocusFret,
        scrollTriggerToken = scrollTriggerToken
    )
}

class FretEarViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = FretStatsRepository(application)
    private val audioEngine = GuitarAudioEngine(application)

    private val _uiState = MutableStateFlow(createInitialState())
    val uiState: StateFlow<FretEarUiState> = _uiState.asStateFlow()

    private var scalePlayJob: Job? = null
    private var earPromptJob: Job? = null
    private var autoAdvanceJob: Job? = null
    private var questionStartTimeMs: Long = 0L

    private fun createInitialState(): FretEarUiState {
        val prefs = repository.loadPreferences()
        val stats = repository.loadAllStats()
        val bestCombo = repository.loadBestCombo()
        val activeNotes = GuitarTheory.getActivePositionNotes(prefs.position, prefs.scaleMode, 0)
        return FretEarUiState(
            position = prefs.position,
            scaleMode = prefs.scaleMode,
            labelMode = prefs.labelMode,
            heatmapEnabled = prefs.heatmapEnabled,
            bpm = prefs.bpm,
            findScope = prefs.findScope,
            earRefMode = prefs.earRefMode,
            earExactOctave = prefs.earExactOctave,
            activePositionNotes = activeNotes,
            bestCombo = bestCombo,
            cellStats = stats,
            scrollFocusFret = prefs.position.focusStartFret,
            audioSourceMode = audioEngine.audioSourceMode
        )
    }

    private fun persistPrefs(state: FretEarUiState) {
        repository.savePreferences(
            UserPreferences(
                position = state.position,
                scaleMode = state.scaleMode,
                labelMode = state.labelMode,
                heatmapEnabled = state.heatmapEnabled,
                bpm = state.bpm,
                findScope = state.findScope,
                earRefMode = state.earRefMode,
                earExactOctave = state.earExactOctave
            )
        )
    }

    // -------------------------------------------------------------------------
    // Top Bar & Preference Controls
    // -------------------------------------------------------------------------

    fun selectMode(mode: TrainingMode) {
        if (_uiState.value.mode == mode) return
        stopAllBackgroundPlayback()
        _uiState.update {
            it.copy(
                mode = mode,
                combo = 0,
                isAwaitingNext = false,
                feedbackText = "",
                feedbackKind = FeedbackKind.NEUTRAL,
                revealedCorrectCoords = emptySet(),
                unisonGhostCoords = emptySet(),
                wrongFlashCoord = null,
                playbackHighlightCoord = null,
                quizTargetCoord = null
            )
        }
        if (mode != TrainingMode.EXPLORE) {
            generateNextQuestion()
        }
    }

    fun selectPosition(position: FretboardPosition) {
        stopAllBackgroundPlayback()
        val updated = _uiState.updateAndGet { state ->
            val activeNotes = GuitarTheory.getActivePositionNotes(position, state.scaleMode, state.rootOffset)
            state.copy(
                position = position,
                activePositionNotes = activeNotes,
                scrollFocusFret = position.focusStartFret,
                scrollTriggerToken = state.scrollTriggerToken + 1,
                isAwaitingNext = false,
                feedbackText = "",
                feedbackKind = FeedbackKind.NEUTRAL,
                revealedCorrectCoords = emptySet(),
                unisonGhostCoords = emptySet(),
                wrongFlashCoord = null
            )
        }
        persistPrefs(updated)
        if (updated.mode != TrainingMode.EXPLORE) {
            generateNextQuestion()
        }
    }

    fun toggleScaleMode() {
        stopAllBackgroundPlayback()
        val updated = _uiState.updateAndGet { state ->
            val nextScale = if (state.scaleMode == ScaleMode.DIATONIC) ScaleMode.CHROMATIC else ScaleMode.DIATONIC
            val activeNotes = GuitarTheory.getActivePositionNotes(state.position, nextScale, state.rootOffset)
            state.copy(
                scaleMode = nextScale,
                activePositionNotes = activeNotes,
                feedbackText = "",
                feedbackKind = FeedbackKind.NEUTRAL,
                revealedCorrectCoords = emptySet(),
                unisonGhostCoords = emptySet(),
                wrongFlashCoord = null,
                isAwaitingNext = false
            )
        }
        persistPrefs(updated)
        if (updated.mode != TrainingMode.EXPLORE) {
            generateNextQuestion()
        }
    }

    fun selectLabelMode(labelMode: LabelMode) {
        val updated = _uiState.updateAndGet { it.copy(labelMode = labelMode) }
        persistPrefs(updated)
    }

    fun cycleLabelMode() {
        val values = LabelMode.entries
        val next = values[(_uiState.value.labelMode.ordinal + 1) % values.size]
        selectLabelMode(next)
    }

    fun toggleHeatmap() {
        val updated = _uiState.updateAndGet { it.copy(heatmapEnabled = !it.heatmapEnabled) }
        persistPrefs(updated)
    }

    fun selectChordOverlay(chord: ChordOverlay) {
        _uiState.update { it.copy(chordOverlay = chord) }
    }

    fun cycleBpm() {
        val updated = _uiState.updateAndGet { it.copy(bpm = it.bpm.next()) }
        persistPrefs(updated)
        if (updated.isScalePlaying) {
            startScaleAutoPlay()
        }
    }

    fun toggleFindScope() {
        val updated = _uiState.updateAndGet {
            val next = if (it.findScope == FindScope.SPECIFIC_STRING) FindScope.GLOBAL_POSITION else FindScope.SPECIFIC_STRING
            it.copy(findScope = next)
        }
        persistPrefs(updated)
        if (updated.mode == TrainingMode.FIND_POSITION) {
            generateNextQuestion()
        }
    }

    fun toggleEarReferenceMode() {
        val updated = _uiState.updateAndGet {
            val next = if (it.earRefMode == EarReferenceMode.SINGLE_C4) EarReferenceMode.C_CHORD_STRUM else EarReferenceMode.SINGLE_C4
            it.copy(earRefMode = next)
        }
        persistPrefs(updated)
        if (updated.mode == TrainingMode.EAR_TRAINING) {
            replayEarReference()
        }
    }

    fun toggleEarExactOctave() {
        val updated = _uiState.updateAndGet { it.copy(earExactOctave = !it.earExactOctave) }
        persistPrefs(updated)
    }

    fun setStatsDialogVisible(visible: Boolean) {
        _uiState.update { it.copy(showStatsDialog = visible) }
    }

    fun resetAllStats() {
        repository.resetAllStats()
        _uiState.update {
            it.copy(
                cellStats = emptyMap(),
                combo = 0,
                bestCombo = 0
            )
        }
    }

    // -------------------------------------------------------------------------
    // Explore Mode: Scale Auto-Play with Built-in Metronome
    // -------------------------------------------------------------------------

    fun toggleScaleAutoPlay() {
        if (_uiState.value.isScalePlaying) {
            stopScaleAutoPlay()
        } else {
            startScaleAutoPlay()
        }
    }

    private fun startScaleAutoPlay() {
        scalePlayJob?.cancel()
        val snapshot = _uiState.value
        val sequence = GuitarTheory.getScalePlaybackSequence(snapshot.position, snapshot.rootOffset)
        if (sequence.isEmpty()) return

        _uiState.update { it.copy(isScalePlaying = true) }

        scalePlayJob = viewModelScope.launch {
            var beatIndex = 0
            for (entry in sequence) {
                val bpmNow = _uiState.value.bpm.bpm
                val intervalMs = (60_000L / bpmNow).coerceAtLeast(300L)

                audioEngine.playMetronomeClick(accent = beatIndex % 4 == 0)
                pluckWithVisual(entry.coord, recordExploreNote = true)

                _uiState.update { state ->
                    val shouldScroll = state.position == FretboardPosition.FULL
                    state.copy(
                        playbackHighlightCoord = entry.coord,
                        scrollFocusFret = if (shouldScroll) {
                            (entry.coord.fret - 2).coerceAtLeast(0).toFloat()
                        } else {
                            state.scrollFocusFret
                        },
                        scrollTriggerToken = if (shouldScroll) state.scrollTriggerToken + 1 else state.scrollTriggerToken
                    )
                }

                beatIndex++
                delay(intervalMs)
            }
            _uiState.update { it.copy(isScalePlaying = false, playbackHighlightCoord = null) }
        }
    }

    private fun stopScaleAutoPlay() {
        scalePlayJob?.cancel()
        scalePlayJob = null
        _uiState.update { it.copy(isScalePlaying = false, playbackHighlightCoord = null) }
    }

    // -------------------------------------------------------------------------
    // Fretboard Zero-Latency Press Handling
    // -------------------------------------------------------------------------

    fun onFretPressed(coord: FretCoord) {
        val state = _uiState.value
        when (state.mode) {
            TrainingMode.EXPLORE -> {
                if (state.isScalePlaying) stopScaleAutoPlay()
                pluckWithVisual(coord, recordExploreNote = true)
            }

            TrainingMode.NOTE_ID -> {
                // Tapping the highlighted mystery fret replays its pitch
                if (coord == state.quizTargetCoord) {
                    pluckWithVisual(coord, recordExploreNote = false)
                }
            }

            TrainingMode.FIND_POSITION -> {
                pluckWithVisual(coord, recordExploreNote = false)
                if (!state.isAwaitingNext) {
                    evaluateFindPositionAnswer(coord)
                }
            }

            TrainingMode.EAR_TRAINING -> {
                pluckWithVisual(coord, recordExploreNote = false)
                if (!state.isAwaitingNext) {
                    evaluateEarTrainingAnswer(coord)
                }
            }
        }
    }

    private fun pluckWithVisual(coord: FretCoord, recordExploreNote: Boolean) {
        audioEngine.pluck(coord.stringIndex, coord.fret)
        val now = System.currentTimeMillis()
        val note = GuitarTheory.noteInfoFor(coord, _uiState.value.rootOffset)
        _uiState.update { state ->
            val nextTimes = state.stringPluckTimesMs.copyOf()
            val nextFrets = state.stringPluckFrets.copyOf()
            nextTimes[coord.stringIndex] = now
            nextFrets[coord.stringIndex] = coord.fret
            state.copy(
                lastPressedCoord = coord,
                lastPressedTimeMs = now,
                stringPluckTimesMs = nextTimes,
                stringPluckFrets = nextFrets,
                lastPluckedCoord = if (recordExploreNote) coord else state.lastPluckedCoord,
                lastPluckedNote = if (recordExploreNote) note else state.lastPluckedNote
            )
        }
    }

    // -------------------------------------------------------------------------
    // Quiz Generation & Evaluation (Note ID / Find Position / Ear Training)
    // -------------------------------------------------------------------------

    fun requestNextQuestionNow() {
        autoAdvanceJob?.cancel()
        generateNextQuestion()
    }

    private fun generateNextQuestion() {
        autoAdvanceJob?.cancel()
        earPromptJob?.cancel()

        val state = _uiState.value
        val candidates = state.activePositionNotes.keys.toList()
        if (candidates.isEmpty()) return

        val target = repository.pickWeightedCoord(
            candidates = candidates,
            stats = state.cellStats,
            exclude = state.quizTargetCoord
        )
        val targetNote = GuitarTheory.noteInfoFor(target, state.rootOffset)

        val prompt = when (state.mode) {
            TrainingMode.NOTE_ID ->
                "识别高亮音：${target.stringNumber} 弦 ${target.fret} 品"
            TrainingMode.FIND_POSITION -> {
                if (state.findScope == FindScope.SPECIFIC_STRING) {
                    "请找出：${target.stringNumber} 弦上的 ${targetNote.solfege} (${targetNote.jianpu} / ${targetNote.noteName})"
                } else {
                    "当前把位找出：${targetNote.noteNameWithOctave} · ${targetNote.jianpu} (${targetNote.solfege})"
                }
            }
            TrainingMode.EAR_TRAINING ->
                if (state.earExactOctave) "听音辨位（精确八度）：点击指板作答" else "听音辨位（认对音级即可）：点击指板作答"
            TrainingMode.EXPLORE -> ""
        }

        // Keep fretboard focused on target in NOTE_ID so mystery fret is always visible
        val nextFocusFret = when {
            state.mode == TrainingMode.NOTE_ID && state.position == FretboardPosition.FULL ->
                (target.fret - 2).coerceAtLeast(0).toFloat()
            state.position != FretboardPosition.FULL ->
                state.position.focusStartFret
            else ->
                state.scrollFocusFret
        }
        val bumpScroll = state.mode == TrainingMode.NOTE_ID && state.position == FretboardPosition.FULL

        _uiState.update {
            it.copy(
                quizTargetCoord = target,
                quizPromptText = prompt,
                feedbackText = "",
                feedbackKind = FeedbackKind.NEUTRAL,
                isAwaitingNext = false,
                revealedCorrectCoords = emptySet(),
                unisonGhostCoords = emptySet(),
                wrongFlashCoord = null,
                scrollFocusFret = nextFocusFret,
                scrollTriggerToken = if (bumpScroll) it.scrollTriggerToken + 1 else it.scrollTriggerToken
            )
        }

        questionStartTimeMs = System.currentTimeMillis()

        when (state.mode) {
            TrainingMode.NOTE_ID -> {
                pluckWithVisual(target, recordExploreNote = false)
            }
            TrainingMode.FIND_POSITION -> {
                // Play target pitch cleanly without giving away string animation
                audioEngine.pluck(target.stringIndex, target.fret)
            }
            TrainingMode.EAR_TRAINING -> {
                playEarQuestionSequence(target)
            }
            TrainingMode.EXPLORE -> Unit
        }
    }

    /**
     * Evaluates a Note Identification button tap in the bottom answer bar.
     */
    fun submitNoteIdAnswer(selectedPitchClass: Int) {
        val state = _uiState.value
        val target = state.quizTargetCoord ?: return
        if (state.isAwaitingNext) return

        val targetNote = GuitarTheory.noteInfoFor(target, state.rootOffset)
        val isCorrect = selectedPitchClass == targetNote.pitchClass
        val elapsedMs = System.currentTimeMillis() - questionStartTimeMs

        val updatedStats = repository.recordAttempt(state.cellStats, target, isCorrect, elapsedMs)
        val nextCombo = if (isCorrect) state.combo + 1 else 0
        val nextBest = maxOf(state.bestCombo, nextCombo)
        if (nextBest > state.bestCombo) repository.saveBestCombo(nextBest)

        if (isCorrect) {
            _uiState.update {
                it.copy(
                    cellStats = updatedStats,
                    combo = nextCombo,
                    bestCombo = nextBest,
                    isAwaitingNext = true,
                    revealedCorrectCoords = setOf(target),
                    wrongFlashCoord = null,
                    feedbackKind = FeedbackKind.CORRECT,
                    feedbackText = "✓ 正确！${targetNote.noteNameWithOctave} · ${targetNote.jianpu} (${targetNote.solfege})"
                )
            }
            scheduleAutoAdvance(680L)
        } else {
            audioEngine.pluck(target.stringIndex, target.fret)
            _uiState.update {
                it.copy(
                    cellStats = updatedStats,
                    combo = 0,
                    isAwaitingNext = true,
                    wrongFlashCoord = target,
                    revealedCorrectCoords = emptySet(),
                    feedbackKind = FeedbackKind.WRONG,
                    feedbackText = "✗ 正确：${targetNote.noteNameWithOctave} · ${targetNote.jianpu} (${targetNote.solfege}) · ${targetNote.degreeDesc}"
                )
            }
            scheduleAutoAdvance(1850L)
        }
    }

    private fun evaluateFindPositionAnswer(tapped: FretCoord) {
        val state = _uiState.value
        val target = state.quizTargetCoord ?: return
        val targetNote = GuitarTheory.noteInfoFor(target, state.rootOffset)
        val tappedNote = GuitarTheory.noteInfoFor(tapped, state.rootOffset)
        val elapsedMs = System.currentTimeMillis() - questionStartTimeMs

        val isCorrect = when (state.findScope) {
            FindScope.SPECIFIC_STRING -> {
                tapped.stringIndex == target.stringIndex &&
                    tappedNote.pitchClass == targetNote.pitchClass &&
                    tapped in state.activePositionNotes
            }
            FindScope.GLOBAL_POSITION -> {
                // Same-pitch unison tolerance across strings
                tappedNote.midi == targetNote.midi
            }
        }

        val statCoord = if (isCorrect) tapped else target
        val updatedStats = repository.recordAttempt(state.cellStats, statCoord, isCorrect, elapsedMs)
        val nextCombo = if (isCorrect) state.combo + 1 else 0
        val nextBest = maxOf(state.bestCombo, nextCombo)
        if (nextBest > state.bestCombo) repository.saveBestCombo(nextBest)

        if (isCorrect) {
            val unisonGhosts = if (state.findScope == FindScope.GLOBAL_POSITION) {
                GuitarTheory.findSameMidiCoords(targetNote.midi)
                    .filter { it != tapped }
                    .toSet()
            } else {
                emptySet()
            }
            val unisonSuffix = if (unisonGhosts.isNotEmpty()) "（虚线已标出异弦同音）" else ""

            _uiState.update {
                it.copy(
                    cellStats = updatedStats,
                    combo = nextCombo,
                    bestCombo = nextBest,
                    isAwaitingNext = true,
                    revealedCorrectCoords = setOf(tapped),
                    unisonGhostCoords = unisonGhosts,
                    wrongFlashCoord = null,
                    feedbackKind = FeedbackKind.CORRECT,
                    feedbackText = "✓ 命中！${tapped.stringNumber}弦${tapped.fret}品 ${tappedNote.noteNameWithOctave}$unisonSuffix"
                )
            }
            scheduleAutoAdvance(if (unisonGhosts.isNotEmpty()) 1250L else 780L)
        } else {
            val correctReveals = if (state.findScope == FindScope.GLOBAL_POSITION) {
                GuitarTheory.findSameMidiCoords(targetNote.midi, state.activePositionNotes.keys)
                    .ifEmpty { listOf(target) }
                    .toSet()
            } else {
                setOf(target)
            }
            _uiState.update {
                it.copy(
                    cellStats = updatedStats,
                    combo = 0,
                    isAwaitingNext = true,
                    wrongFlashCoord = tapped,
                    revealedCorrectCoords = correctReveals,
                    unisonGhostCoords = emptySet(),
                    feedbackKind = FeedbackKind.WRONG,
                    feedbackText = "✗ 点了 ${tappedNote.noteNameWithOctave}(${tappedNote.jianpu}) · 正确在 ${target.stringNumber}弦${target.fret}品"
                )
            }
            scheduleAutoAdvance(1750L)
        }
    }

    private fun evaluateEarTrainingAnswer(tapped: FretCoord) {
        val state = _uiState.value
        val target = state.quizTargetCoord ?: return
        val targetNote = GuitarTheory.noteInfoFor(target, state.rootOffset)
        val tappedNote = GuitarTheory.noteInfoFor(tapped, state.rootOffset)
        val elapsedMs = System.currentTimeMillis() - questionStartTimeMs

        val isCorrect = if (state.earExactOctave) {
            tappedNote.midi == targetNote.midi
        } else {
            tappedNote.pitchClass == targetNote.pitchClass
        }

        val updatedStats = repository.recordAttempt(state.cellStats, target, isCorrect, elapsedMs)
        val nextCombo = if (isCorrect) state.combo + 1 else 0
        val nextBest = maxOf(state.bestCombo, nextCombo)
        if (nextBest > state.bestCombo) repository.saveBestCombo(nextBest)

        if (isCorrect) {
            val exactHit = tappedNote.midi == targetNote.midi
            val reveals = if (exactHit) setOf(tapped) else setOf(tapped, target)
            val msg = if (exactHit) {
                "✓ 听辨精准！${targetNote.noteNameWithOctave} · ${targetNote.jianpu} (${targetNote.solfege})"
            } else {
                "✓ 音级正确！原八度在 ${target.stringNumber}弦${target.fret}品 (${targetNote.noteNameWithOctave})"
            }
            _uiState.update {
                it.copy(
                    cellStats = updatedStats,
                    combo = nextCombo,
                    bestCombo = nextBest,
                    isAwaitingNext = true,
                    revealedCorrectCoords = reveals,
                    wrongFlashCoord = null,
                    feedbackKind = FeedbackKind.CORRECT,
                    feedbackText = msg
                )
            }
            scheduleAutoAdvance(if (exactHit) 920L else 1450L)
        } else {
            _uiState.update {
                it.copy(
                    cellStats = updatedStats,
                    combo = 0,
                    isAwaitingNext = true,
                    wrongFlashCoord = tapped,
                    revealedCorrectCoords = setOf(target),
                    feedbackKind = FeedbackKind.WRONG,
                    feedbackText = "✗ 听了 ${targetNote.noteNameWithOctave}(${targetNote.jianpu})，你选了 ${tappedNote.noteNameWithOctave}(${tappedNote.jianpu})"
                )
            }
            scheduleAutoAdvance(1850L)
        }
    }

    // -------------------------------------------------------------------------
    // Ear Training Reference + Target Audio Playback
    // -------------------------------------------------------------------------

    private fun playEarQuestionSequence(target: FretCoord) {
        earPromptJob?.cancel()
        earPromptJob = viewModelScope.launch {
            _uiState.update { it.copy(isEarPlayingPrompt = true) }
            playReferenceAudio(_uiState.value.earRefMode)
            // Exact 0.8s anchor-to-target cadence per spec
            delay(800L)
            audioEngine.pluck(target.stringIndex, target.fret)
            questionStartTimeMs = System.currentTimeMillis()
            _uiState.update { it.copy(isEarPlayingPrompt = false) }
        }
    }

    fun replayEarReference() {
        playReferenceAudio(_uiState.value.earRefMode)
    }

    fun replayTargetNote() {
        val target = _uiState.value.quizTargetCoord ?: return
        audioEngine.pluck(target.stringIndex, target.fret)
    }

    private fun playReferenceAudio(refMode: EarReferenceMode) {
        when (refMode) {
            EarReferenceMode.SINGLE_C4 -> {
                val c4 = GuitarTheory.REFERENCE_C4_COORD
                audioEngine.pluck(c4.stringIndex, c4.fret)
            }
            EarReferenceMode.C_CHORD_STRUM -> {
                audioEngine.playChordStrum(GuitarTheory.C_MAJOR_CHORD_STRUM_COORDS, strumDelayMs = 36L)
            }
        }
    }

    private fun scheduleAutoAdvance(delayMs: Long) {
        autoAdvanceJob?.cancel()
        autoAdvanceJob = viewModelScope.launch {
            delay(delayMs)
            if (_uiState.value.mode != TrainingMode.EXPLORE) {
                generateNextQuestion()
            }
        }
    }

    private fun stopAllBackgroundPlayback() {
        stopScaleAutoPlay()
        earPromptJob?.cancel()
        autoAdvanceJob?.cancel()
    }

    override fun onCleared() {
        super.onCleared()
        stopAllBackgroundPlayback()
        audioEngine.release()
    }
}
