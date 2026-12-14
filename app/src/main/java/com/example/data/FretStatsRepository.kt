package com.example.data

import android.content.Context
import android.content.SharedPreferences
import com.example.model.BpmOption
import com.example.model.EarReferenceMode
import com.example.model.FindScope
import com.example.model.FretCoord
import com.example.model.FretboardPosition
import com.example.model.GuitarTheory
import com.example.model.LabelMode
import com.example.model.ScaleMode
import kotlin.random.Random

data class CellStats(
    val weight: Float = 1.0f,
    val attempts: Int = 0,
    val correct: Int = 0,
    val consecutiveCorrect: Int = 0,
    val totalResponseMs: Long = 0L
) {
    val accuracy: Float
        get() = if (attempts == 0) 0f else correct.toFloat() / attempts.toFloat()

    val avgResponseMs: Long
        get() = if (attempts == 0) 0L else totalResponseMs / attempts

    /**
     * Mastery score in 0f..1f blending historical accuracy (70%) and response speed (30%).
     * Returns null when the cell has never been tested.
     */
    val masteryScore: Float?
        get() {
            if (attempts == 0) return null
            val speedScore = ((4500f - avgResponseMs.toFloat()) / 3500f).coerceIn(0f, 1f)
            return (accuracy * 0.72f + speedScore * 0.28f).coerceIn(0f, 1f)
        }

    fun serialize(): String = "$weight,$attempts,$correct,$consecutiveCorrect,$totalResponseMs"

    companion object {
        fun deserialize(raw: String?): CellStats {
            if (raw.isNullOrBlank()) return CellStats()
            val parts = raw.split(",")
            if (parts.size < 5) return CellStats()
            return CellStats(
                weight = parts[0].toFloatOrNull()?.coerceIn(1.0f, 10.0f) ?: 1.0f,
                attempts = parts[1].toIntOrNull()?.coerceAtLeast(0) ?: 0,
                correct = parts[2].toIntOrNull()?.coerceAtLeast(0) ?: 0,
                consecutiveCorrect = parts[3].toIntOrNull()?.coerceAtLeast(0) ?: 0,
                totalResponseMs = parts[4].toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            )
        }
    }
}

data class UserPreferences(
    val position: FretboardPosition = FretboardPosition.OPEN,
    val scaleMode: ScaleMode = ScaleMode.DIATONIC,
    val labelMode: LabelMode = LabelMode.BOTH,
    val heatmapEnabled: Boolean = false,
    val bpm: BpmOption = BpmOption.BPM_80,
    val findScope: FindScope = FindScope.SPECIFIC_STRING,
    val earRefMode: EarReferenceMode = EarReferenceMode.C_CHORD_STRUM,
    val earExactOctave: Boolean = false
)

class FretStatsRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadAllStats(): Map<FretCoord, CellStats> {
        val result = HashMap<FretCoord, CellStats>(GuitarTheory.STRING_COUNT * GuitarTheory.FRET_COUNT)
        for (s in 0 until GuitarTheory.STRING_COUNT) {
            for (f in 0..GuitarTheory.MAX_FRET) {
                val raw = prefs.getString(cellKey(s, f), null)
                if (raw != null) {
                    result[FretCoord(s, f)] = CellStats.deserialize(raw)
                }
            }
        }
        return result
    }

    fun recordAttempt(
        currentStats: Map<FretCoord, CellStats>,
        coord: FretCoord,
        isCorrect: Boolean,
        responseTimeMs: Long
    ): Map<FretCoord, CellStats> {
        val clampedTime = responseTimeMs.coerceIn(100L, 30_000L)
        val prev = currentStats[coord] ?: CellStats()
        val isSlow = clampedTime > SLOW_THRESHOLD_MS

        val nextWeight: Float
        val nextConsecutive: Int

        if (!isCorrect || isSlow) {
            // Boost review frequency on mistakes or slow (>4s) recall
            nextWeight = (prev.weight * WRONG_OR_SLOW_MULTIPLIER).coerceAtMost(MAX_WEIGHT)
            nextConsecutive = 0
        } else {
            nextConsecutive = prev.consecutiveCorrect + 1
            nextWeight = if (nextConsecutive >= DECAY_STREAK_THRESHOLD) {
                val decayed = 1.0f + (prev.weight - 1.0f) * 0.55f
                if (decayed < 1.08f) 1.0f else decayed
            } else {
                prev.weight
            }
        }

        val updated = CellStats(
            weight = nextWeight,
            attempts = prev.attempts + 1,
            correct = prev.correct + if (isCorrect) 1 else 0,
            consecutiveCorrect = nextConsecutive,
            totalResponseMs = prev.totalResponseMs + clampedTime
        )

        prefs.edit()
            .putString(cellKey(coord.stringIndex, coord.fret), updated.serialize())
            .apply()

        val nextMap = HashMap(currentStats)
        nextMap[coord] = updated
        return nextMap
    }

    fun pickWeightedCoord(
        candidates: List<FretCoord>,
        stats: Map<FretCoord, CellStats>,
        exclude: FretCoord? = null
    ): FretCoord {
        require(candidates.isNotEmpty()) { "Candidates list must not be empty" }
        val pool = if (exclude != null && candidates.size > 1) {
            candidates.filter { it != exclude }
        } else {
            candidates
        }
        var totalWeight = 0.0
        for (coord in pool) {
            totalWeight += (stats[coord]?.weight ?: 1.0f).toDouble()
        }
        var threshold = Random.nextDouble() * totalWeight
        for (coord in pool) {
            threshold -= (stats[coord]?.weight ?: 1.0f).toDouble()
            if (threshold <= 0.0) {
                return coord
            }
        }
        return pool.last()
    }

    fun loadBestCombo(): Int = prefs.getInt(KEY_BEST_COMBO, 0)

    fun saveBestCombo(bestCombo: Int) {
        prefs.edit().putInt(KEY_BEST_COMBO, bestCombo).apply()
    }

    fun loadPreferences(): UserPreferences {
        val pos = runCatching {
            FretboardPosition.valueOf(prefs.getString(KEY_POSITION, FretboardPosition.OPEN.name)!!)
        }.getOrDefault(FretboardPosition.OPEN)
        val scale = runCatching {
            ScaleMode.valueOf(prefs.getString(KEY_SCALE_MODE, ScaleMode.DIATONIC.name)!!)
        }.getOrDefault(ScaleMode.DIATONIC)
        val label = runCatching {
            LabelMode.valueOf(prefs.getString(KEY_LABEL_MODE, LabelMode.BOTH.name)!!)
        }.getOrDefault(LabelMode.BOTH)
        val bpm = runCatching {
            BpmOption.valueOf(prefs.getString(KEY_BPM, BpmOption.BPM_80.name)!!)
        }.getOrDefault(BpmOption.BPM_80)
        val scope = runCatching {
            FindScope.valueOf(prefs.getString(KEY_FIND_SCOPE, FindScope.SPECIFIC_STRING.name)!!)
        }.getOrDefault(FindScope.SPECIFIC_STRING)
        val earRef = runCatching {
            EarReferenceMode.valueOf(prefs.getString(KEY_EAR_REF, EarReferenceMode.C_CHORD_STRUM.name)!!)
        }.getOrDefault(EarReferenceMode.C_CHORD_STRUM)

        return UserPreferences(
            position = pos,
            scaleMode = scale,
            labelMode = label,
            heatmapEnabled = prefs.getBoolean(KEY_HEATMAP, false),
            bpm = bpm,
            findScope = scope,
            earRefMode = earRef,
            earExactOctave = prefs.getBoolean(KEY_EAR_EXACT_OCTAVE, false)
        )
    }

    fun savePreferences(p: UserPreferences) {
        prefs.edit()
            .putString(KEY_POSITION, p.position.name)
            .putString(KEY_SCALE_MODE, p.scaleMode.name)
            .putString(KEY_LABEL_MODE, p.labelMode.name)
            .putBoolean(KEY_HEATMAP, p.heatmapEnabled)
            .putString(KEY_BPM, p.bpm.name)
            .putString(KEY_FIND_SCOPE, p.findScope.name)
            .putString(KEY_EAR_REF, p.earRefMode.name)
            .putBoolean(KEY_EAR_EXACT_OCTAVE, p.earExactOctave)
            .apply()
    }

    fun resetAllStats() {
        val editor = prefs.edit()
        for (s in 0 until GuitarTheory.STRING_COUNT) {
            for (f in 0..GuitarTheory.MAX_FRET) {
                editor.remove(cellKey(s, f))
            }
        }
        editor.putInt(KEY_BEST_COMBO, 0)
        editor.apply()
    }

    private fun cellKey(stringIndex: Int, fret: Int): String = "cell_${stringIndex}_${fret}"

    companion object {
        private const val PREFS_NAME = "fretear_studio_prefs"
        private const val KEY_BEST_COMBO = "best_combo"
        private const val KEY_POSITION = "pref_position"
        private const val KEY_SCALE_MODE = "pref_scale_mode"
        private const val KEY_LABEL_MODE = "pref_label_mode"
        private const val KEY_HEATMAP = "pref_heatmap"
        private const val KEY_BPM = "pref_bpm"
        private const val KEY_FIND_SCOPE = "pref_find_scope"
        private const val KEY_EAR_REF = "pref_ear_ref"
        private const val KEY_EAR_EXACT_OCTAVE = "pref_ear_exact_octave"

        private const val SLOW_THRESHOLD_MS = 4000L
        private const val WRONG_OR_SLOW_MULTIPLIER = 1.8f
        private const val MAX_WEIGHT = 10.0f
        private const val DECAY_STREAK_THRESHOLD = 3
    }
}
