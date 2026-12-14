package com.example.model

import kotlin.math.pow

/**
 * Fretboard coordinate:
 * [stringIndex] 0 = 6th string (low E2), 5 = 1st string (high E4).
 * [fret] 0..15 (0 = open string).
 */
data class FretCoord(
    val stringIndex: Int,
    val fret: Int
) {
    /** Musician-facing string number: 6 (thickest) down to 1 (thinnest). */
    val stringNumber: Int get() = 6 - stringIndex
}

/**
 * Explicit scale note entry inside a CAGED / Mi-Sol-La-Si-Re position shape.
 * [finger] 0 = open string, 1..4 = index..pinky left-hand fingering.
 */
data class ScalePositionNote(
    val coord: FretCoord,
    val finger: Int
)

data class NoteInfo(
    val midi: Int,
    val pitchClass: Int,
    val octave: Int,
    val noteName: String,
    val noteNameWithOctave: String,
    val jianpu: String,
    val solfege: String,
    val degreeDesc: String,
    val isDiatonic: Boolean,
    val isTonic: Boolean,
    val frequencyHz: Double
) {
    /**
     * Standard Jianpu octave offset relative to middle C4..B4 (0 = middle octave,
     * +1 = one dot above, -1 = one dot below, -2 = two dots below).
     */
    val jianpuOctaveShift: Int get() = octave - 4
}

enum class TrainingMode(val label: String) {
    EXPLORE("探索"),
    NOTE_ID("认音"),
    FIND_POSITION("找把位"),
    EAR_TRAINING("练耳")
}

enum class ScaleMode(val label: String) {
    DIATONIC("自然大调"),
    CHROMATIC("12半音阶")
}

enum class LabelMode(val label: String) {
    NOTE_NAME("音名"),
    JIANPU("简谱"),
    BOTH("双显"),
    FINGER("指法1-4")
}

enum class FindScope(val label: String) {
    SPECIFIC_STRING("指定弦"),
    GLOBAL_POSITION("全局把位")
}

enum class EarReferenceMode(val label: String) {
    SINGLE_C4("单音C4"),
    C_CHORD_STRUM("C和弦扫弦")
}

enum class BpmOption(val bpm: Int) {
    BPM_60(60),
    BPM_80(80),
    BPM_100(100);

    fun next(): BpmOption = when (this) {
        BPM_60 -> BPM_80
        BPM_80 -> BPM_100
        BPM_100 -> BPM_60
    }
}

enum class ChordOverlay(
    val shortLabel: String,
    val detailLabel: String,
    val relativePitchClasses: Set<Int>
) {
    NONE("无", "关闭和弦透视", emptySet()),
    C_MAJ("C", "C (1-3-5)", setOf(0, 4, 7)),
    A_MIN("Am", "Am (6-1-3)", setOf(9, 0, 4)),
    F_MAJ("F", "F (4-6-1)", setOf(5, 9, 0)),
    G_MAJ("G", "G (5-7-2)", setOf(7, 11, 2))
}

enum class FretboardPosition(
    val shortLabel: String,
    val fullLabel: String,
    val displayFretRange: IntRange,
    val focusStartFret: Float
) {
    OPEN("开放", "开放把位 (0–3品)", 0..3, 0f),
    MI("Mi型", "Mi 型 (0–3品)", 0..3, 0f),
    SOL("Sol型", "Sol 型 (2–5品)", 2..6, 1.8f),
    LA("La型", "La 型 (4–8品)", 4..8, 3.8f),
    SI("Si型", "Si 型 (7–10品)", 7..10, 6.4f),
    RE("Re型", "Re 型 (8–13品)", 8..13, 8.0f),
    FULL("全指板", "全指板 (0–15品)", 0..15, 0f)
}

object GuitarTheory {
    const val STRING_COUNT = 6
    const val MAX_FRET = 15
    const val FRET_COUNT = MAX_FRET + 1

    /** Standard tuning open-string MIDI numbers: 6th (E2) to 1st (E4). */
    val OPEN_STRING_MIDI = intArrayOf(40, 45, 50, 55, 59, 64)

    /** Open string display labels from 6th string to 1st string. */
    val OPEN_STRING_NAMES = arrayOf("E2", "A2", "D3", "G3", "B3", "E4")

    private val NOTE_NAMES_SHARP = arrayOf(
        "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"
    )

    private val JIANPU_RELATIVE = arrayOf(
        "1", "#1", "2", "#2", "3", "4", "#4", "5", "#5", "6", "#6", "7"
    )

    private val SOLFEGE_RELATIVE = arrayOf(
        "Do", "#Do", "Re", "#Re", "Mi", "Fa", "#Fa", "Sol", "#Sol", "La", "#La", "Si"
    )

    private val DEGREE_DESCRIPTIONS = arrayOf(
        "主音 (I · Do)",
        "升高主音 (#I)",
        "上主音 (II · Re)",
        "升高上主音 (#II)",
        "中音 (III · Mi)",
        "下属音 (IV · Fa)",
        "增四度 (#IV)",
        "属音 (V · Sol)",
        "升高属音 (#V)",
        "下中音 (VI · La)",
        "降七度 (#VI)",
        "导音 (VII · Si)"
    )

    val MAJOR_SCALE_INTERVALS = setOf(0, 2, 4, 5, 7, 9, 11)

    /** Helper taking musician string number (6..1), fret (0..15), and left-hand finger (0..4). */
    private fun posNote(stringNum: Int, fret: Int, finger: Int): ScalePositionNote =
        ScalePositionNote(FretCoord(stringIndex = 6 - stringNum, fret = fret), finger = finger)

    /**
     * Explicit C Major scale tables for every CAGED / Mi-Sol-La-Si-Re position.
     * Each list is strictly ascending in pitch with zero missing scale tones.
     */
    private val C_MAJOR_EXPLICIT_SHAPES: Map<FretboardPosition, List<ScalePositionNote>> = mapOf(
        FretboardPosition.OPEN to listOf(
            posNote(6, 0, 0), posNote(6, 1, 1), posNote(6, 3, 3),
            posNote(5, 0, 0), posNote(5, 2, 2), posNote(5, 3, 3),
            posNote(4, 0, 0), posNote(4, 2, 2), posNote(4, 3, 3),
            posNote(3, 0, 0), posNote(3, 2, 2),
            posNote(2, 0, 0), posNote(2, 1, 1), posNote(2, 3, 3),
            posNote(1, 0, 0), posNote(1, 1, 1), posNote(1, 3, 3)
        ),
        FretboardPosition.MI to listOf(
            posNote(6, 0, 0), posNote(6, 1, 1), posNote(6, 3, 3),
            posNote(5, 0, 0), posNote(5, 2, 2), posNote(5, 3, 3),
            posNote(4, 0, 0), posNote(4, 2, 2), posNote(4, 3, 3),
            posNote(3, 0, 0), posNote(3, 2, 2),
            posNote(2, 0, 0), posNote(2, 1, 1), posNote(2, 3, 3),
            posNote(1, 0, 0), posNote(1, 1, 1), posNote(1, 3, 3)
        ),
        FretboardPosition.SOL to listOf(
            posNote(6, 3, 2), posNote(6, 5, 4),
            posNote(5, 2, 1), posNote(5, 3, 2), posNote(5, 5, 4),
            posNote(4, 2, 1), posNote(4, 3, 2), posNote(4, 5, 4),
            posNote(3, 2, 1), posNote(3, 4, 3), posNote(3, 5, 4),
            posNote(2, 3, 1), posNote(2, 5, 3), posNote(2, 6, 4),
            posNote(1, 3, 1), posNote(1, 5, 3)
        ),
        FretboardPosition.LA to listOf(
            posNote(6, 5, 1), posNote(6, 7, 3), posNote(6, 8, 4),
            posNote(5, 5, 1), posNote(5, 7, 3), posNote(5, 8, 4),
            posNote(4, 5, 1), posNote(4, 7, 3),
            posNote(3, 4, 1), posNote(3, 5, 2), posNote(3, 7, 4),
            posNote(2, 5, 1), posNote(2, 6, 2), posNote(2, 8, 4),
            posNote(1, 5, 1), posNote(1, 7, 3), posNote(1, 8, 4)
        ),
        FretboardPosition.SI to listOf(
            posNote(6, 7, 1), posNote(6, 8, 2), posNote(6, 10, 4),
            posNote(5, 7, 1), posNote(5, 8, 2), posNote(5, 10, 4),
            posNote(4, 7, 1), posNote(4, 9, 3), posNote(4, 10, 4),
            posNote(3, 7, 1), posNote(3, 9, 3), posNote(3, 10, 4),
            posNote(2, 8, 2), posNote(2, 10, 4),
            posNote(1, 7, 1), posNote(1, 8, 2), posNote(1, 10, 4)
        ),
        FretboardPosition.RE to listOf(
            posNote(6, 10, 2), posNote(6, 12, 4),
            posNote(5, 8, 1), posNote(5, 10, 2), posNote(5, 12, 4),
            posNote(4, 9, 1), posNote(4, 10, 2), posNote(4, 12, 4),
            posNote(3, 9, 1), posNote(3, 10, 2), posNote(3, 12, 4),
            posNote(2, 10, 1), posNote(2, 12, 3), posNote(2, 13, 4),
            posNote(1, 10, 1), posNote(1, 12, 3), posNote(1, 13, 4)
        )
    )

    /** Standard open C major chord voicings for Ear Training chord-strum reference. */
    val C_MAJOR_CHORD_STRUM_COORDS: List<FretCoord> = listOf(
        FretCoord(stringIndex = 1, fret = 3), // 5th string C3
        FretCoord(stringIndex = 2, fret = 2), // 4th string E3
        FretCoord(stringIndex = 3, fret = 0), // 3rd string G3
        FretCoord(stringIndex = 4, fret = 1), // 2nd string C4
        FretCoord(stringIndex = 5, fret = 0)  // 1st string E4
    )

    /** Middle C4 coordinate on 2nd string 1st fret (MIDI 60). */
    val REFERENCE_C4_COORD = FretCoord(stringIndex = 4, fret = 1)

    fun midiFor(stringIndex: Int, fret: Int): Int =
        OPEN_STRING_MIDI[stringIndex.coerceIn(0, STRING_COUNT - 1)] + fret

    fun frequencyForMidi(midi: Int): Double =
        440.0 * 2.0.pow((midi - 69) / 12.0)

    fun noteInfoForMidi(midi: Int, rootOffset: Int = 0): NoteInfo {
        val pc = ((midi % 12) + 12) % 12
        val relPc = ((pc - rootOffset) % 12 + 12) % 12
        val octave = (midi / 12) - 1
        val name = NOTE_NAMES_SHARP[pc]
        return NoteInfo(
            midi = midi,
            pitchClass = pc,
            octave = octave,
            noteName = name,
            noteNameWithOctave = "$name$octave",
            jianpu = JIANPU_RELATIVE[relPc],
            solfege = SOLFEGE_RELATIVE[relPc],
            degreeDesc = DEGREE_DESCRIPTIONS[relPc],
            isDiatonic = relPc in MAJOR_SCALE_INTERVALS,
            isTonic = relPc == 0,
            frequencyHz = frequencyForMidi(midi)
        )
    }

    fun noteInfoFor(coord: FretCoord, rootOffset: Int = 0): NoteInfo =
        noteInfoForMidi(midiFor(coord.stringIndex, coord.fret), rootOffset)

    fun noteInfoForPitchClass(pitchClass: Int, rootOffset: Int = 0, octave: Int = 4): NoteInfo {
        val pc = ((pitchClass % 12) + 12) % 12
        val midi = (octave + 1) * 12 + pc
        return noteInfoForMidi(midi, rootOffset)
    }

    fun isChordTone(pitchClass: Int, chord: ChordOverlay, rootOffset: Int = 0): Boolean {
        if (chord == ChordOverlay.NONE) return false
        val relPc = ((pitchClass - rootOffset) % 12 + 12) % 12
        return relPc in chord.relativePitchClasses
    }

    /**
     * Returns the explicit ascending scale notes for a position.
     * Supports future transposition via [rootOffset] (0 = C Major).
     */
    fun getDiatonicScaleNotes(
        position: FretboardPosition,
        rootOffset: Int = 0
    ): List<ScalePositionNote> {
        if (position == FretboardPosition.FULL) {
            val all = mutableListOf<ScalePositionNote>()
            for (s in 0 until STRING_COUNT) {
                for (f in 0..MAX_FRET) {
                    val info = noteInfoForMidi(midiFor(s, f), rootOffset)
                    if (info.isDiatonic) {
                        val finger = if (f == 0) 0 else ((f - 1) % 4) + 1
                        all.add(ScalePositionNote(FretCoord(s, f), finger))
                    }
                }
            }
            return all.sortedWith(compareBy<ScalePositionNote> { midiFor(it.coord.stringIndex, it.coord.fret) }.thenBy { it.coord.stringIndex })
        }

        val baseShape = C_MAJOR_EXPLICIT_SHAPES[position].orEmpty()
        if (rootOffset == 0) return baseShape

        return baseShape.mapNotNull { entry ->
            val shiftedFret = entry.coord.fret + rootOffset
            if (shiftedFret in 0..MAX_FRET) {
                ScalePositionNote(
                    coord = FretCoord(entry.coord.stringIndex, shiftedFret),
                    finger = if (shiftedFret == 0) 0 else entry.finger.coerceIn(1, 4)
                )
            } else {
                null
            }
        }
    }

    /**
     * Returns the ordered ascending list of unique-pitch notes for Scale Auto-Play.
     */
    fun getScalePlaybackSequence(
        position: FretboardPosition,
        rootOffset: Int = 0
    ): List<ScalePositionNote> {
        if (position != FretboardPosition.FULL) {
            return getDiatonicScaleNotes(position, rootOffset)
        }
        // For full fretboard, play a smooth continuous 2.5-octave C major path from low E2 to G5
        val notes = getDiatonicScaleNotes(FretboardPosition.FULL, rootOffset)
        val seenMidi = HashSet<Int>()
        return notes.filter { seenMidi.add(midiFor(it.coord.stringIndex, it.coord.fret)) }
    }

    /**
     * Returns all valid playable/quizzable coordinates for the given position and scale mode,
     * mapped to their suggested left-hand finger (0..4) when known.
     */
    fun getActivePositionNotes(
        position: FretboardPosition,
        scaleMode: ScaleMode,
        rootOffset: Int = 0
    ): Map<FretCoord, Int> {
        val diatonicList = getDiatonicScaleNotes(position, rootOffset)
        if (scaleMode == ScaleMode.DIATONIC) {
            return diatonicList.associate { it.coord to it.finger }
        }

        // Chromatic mode: fill all chromatic frets within the position's span
        val map = LinkedHashMap<FretCoord, Int>()
        diatonicList.forEach { map[it.coord] = it.finger }
        val fretSpan = if (position == FretboardPosition.FULL) {
            0..MAX_FRET
        } else {
            val minF = ((position.displayFretRange.first + rootOffset).coerceIn(0, MAX_FRET))
            val maxF = ((position.displayFretRange.last + rootOffset).coerceIn(0, MAX_FRET))
            minF..maxF
        }
        val anchor = fretSpan.first.coerceAtLeast(1)
        for (s in 0 until STRING_COUNT) {
            for (f in fretSpan) {
                val coord = FretCoord(s, f)
                if (coord !in map) {
                    val suggestedFinger = if (f == 0) 0 else (f - anchor + 1).coerceIn(1, 4)
                    map[coord] = suggestedFinger
                }
            }
        }
        return map
    }

    /**
     * Finds all coordinates on the fretboard that produce the exact same MIDI pitch as [midi],
     * optionally restricted to [allowedCoords].
     */
    fun findSameMidiCoords(
        midi: Int,
        allowedCoords: Set<FretCoord>? = null
    ): List<FretCoord> {
        val result = mutableListOf<FretCoord>()
        for (s in 0 until STRING_COUNT) {
            val fret = midi - OPEN_STRING_MIDI[s]
            if (fret in 0..MAX_FRET) {
                val coord = FretCoord(s, fret)
                if (allowedCoords == null || coord in allowedCoords) {
                    result.add(coord)
                }
            }
        }
        return result
    }

    /**
     * Finds all coordinates matching a pitch class (any octave) within [allowedCoords].
     */
    fun findSamePitchClassCoords(
        pitchClass: Int,
        allowedCoords: Set<FretCoord>? = null
    ): List<FretCoord> {
        val pc = ((pitchClass % 12) + 12) % 12
        val result = mutableListOf<FretCoord>()
        for (s in 0 until STRING_COUNT) {
            for (f in 0..MAX_FRET) {
                if (midiFor(s, f) % 12 == pc) {
                    val coord = FretCoord(s, f)
                    if (allowedCoords == null || coord in allowedCoords) {
                        result.add(coord)
                    }
                }
            }
        }
        return result
    }

    /** Formats a marker label according to the active LabelMode. */
    fun formatMarkerLabel(
        note: NoteInfo,
        finger: Int?,
        labelMode: LabelMode
    ): Pair<String, String?> = when (labelMode) {
        LabelMode.NOTE_NAME -> note.noteName to null
        LabelMode.JIANPU -> note.jianpu to null
        LabelMode.BOTH -> note.noteName to note.jianpu
        LabelMode.FINGER -> {
            val fText = when (finger) {
                null -> note.noteName
                0 -> "空"
                else -> finger.toString()
            }
            fText to null
        }
    }

    /** Answer pitch-class choices for Note Identification mode. */
    fun getAnswerPitchClasses(scaleMode: ScaleMode, rootOffset: Int = 0): List<Int> {
        val intervals = if (scaleMode == ScaleMode.DIATONIC) {
            listOf(0, 2, 4, 5, 7, 9, 11)
        } else {
            (0..11).toList()
        }
        return intervals.map { (it + rootOffset) % 12 }
    }
}
