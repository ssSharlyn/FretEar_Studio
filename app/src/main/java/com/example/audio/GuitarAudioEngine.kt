package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.SoundPool
import android.os.Process
import com.example.model.FretCoord
import com.example.model.GuitarTheory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

enum class AudioSourceMode {
    PER_STRING_SAMPLES,
    SHARED_SAMPLES,
    PHYSICAL_SYNTH
}

/**
 * =========================================================================================
 * FretEar Studio 独立吉他音频引擎 (GuitarAudioEngine)
 * =========================================================================================
 *
 * 支持【三级音源自动检测与无缝降级】：
 *
 * 【级别 1（发烧级）：分弦真实民谣钢弦采样 — 完美还原“同音异弦不同色”】
 *   在 `app/src/main/res/raw/` 按每根弦每隔小三度（0/3/6/9/12/15 品）放入采样：
 *     - 6弦: guitar_s6_f0.ogg, guitar_s6_f3.ogg, guitar_s6_f6.ogg, guitar_s6_f9.ogg, guitar_s6_f12.ogg, guitar_s6_f15.ogg
 *     - 5弦: guitar_s5_f0.ogg ... guitar_s5_f15.ogg
 *     - ... 依次到 1弦: guitar_s1_f0.ogg ... guitar_s1_f15.ogg
 *   只要某根弦放了分弦采样，该弦优先使用本弦最近品格的采样并在 ±1 半音内精准变调。
 *
 * 【级别 2（轻量级）：13 音通用小三度真实采样 — 体积 < 500KB】
 *   将以下 13 个 OGG Vorbis (44.1kHz 单声道、0ms 起音) 放入 `app/src/main/res/raw/`：
 *     guitar_e2.ogg, guitar_g2.ogg, guitar_as2.ogg, guitar_cs3.ogg,
 *     guitar_e3.ogg, guitar_g3.ogg, guitar_as3.ogg, guitar_cs4.ogg,
 *     guitar_e4.ogg, guitar_g4.ogg, guitar_as4.ogg, guitar_cs5.ogg, guitar_e5.ogg
 *
 * 【级别 3（默认兜底）：分弦 + 分把位物理建模 Karplus-Strong 合成引擎】
 *   未放采样时自动运行。按 (stringIndex, fret) 96 格独立建模：
 *   - 6/5/4 磷铜缠绕弦：更温暖的激励频谱、更浑厚的面板木腔共鸣、更柔顺的高频衰减；
 *   - 3/2/1 亮光钢弦：清脆明亮的拨片瞬态与高频泛音；
 *   - 高把位短有效弦长：品格越高、弦长越短、高频阻尼越温润厚实，精准呈现同音异弦的真实音色差。
 * =========================================================================================
 */
class GuitarAudioEngine(context: Context) {

    private val appContext = context.applicationContext
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val isReleased = AtomicBoolean(false)

    // --- SoundPool real samples (Tier 1 per-string + Tier 2 shared 13-note) ---
    private var soundPool: SoundPool? = null
    private val perStringAnchors = Array(GuitarTheory.STRING_COUNT) { linkedMapOf<Int, Int>() } // fret -> soundId
    private val sharedAnchorMap = linkedMapOf<Int, Int>() // anchorMidi -> soundId
    private val activeStringStreams = IntArray(GuitarTheory.STRING_COUNT) { 0 }

    @Volatile
    var audioSourceMode: AudioSourceMode = AudioSourceMode.PHYSICAL_SYNTH
        private set

    val isUsingRealSamples: Boolean
        get() = audioSourceMode != AudioSourceMode.PHYSICAL_SYNTH

    // --- Tier 3: Per-(string, fret) Karplus-Strong synthesis + 6-channel AudioTrack mixer ---
    private val synthBuffers = ConcurrentHashMap<Int, FloatArray>() // key = stringIndex * 32 + fret
    private val voices = Array(GuitarTheory.STRING_COUNT) { StringVoice() }
    private val metronomeVoice = StringVoice()
    private val accentClickBuffer: FloatArray = synthesizeWoodClick(accent = true)
    private val normalClickBuffer: FloatArray = synthesizeWoodClick(accent = false)

    private var audioTrack: AudioTrack? = null
    private var mixerThread: Thread? = null
    private val mixerRunning = AtomicBoolean(false)

    init {
        audioSourceMode = detectAndLoadSamples()
        startAudioMixer()
        if (audioSourceMode == AudioSourceMode.PHYSICAL_SYNTH) {
            pregenerateAllFretNotesAsync()
        }
    }

    private fun detectAndLoadSamples(): AudioSourceMode {
        val perStringRes = Array(GuitarTheory.STRING_COUNT) { mutableListOf<Pair<Int, Int>>() }
        var totalPerStringFound = 0
        for (s in 0 until GuitarTheory.STRING_COUNT) {
            val stringNum = 6 - s
            for (anchorFret in PER_STRING_ANCHOR_FRETS) {
                val resName = "guitar_s${stringNum}_f${anchorFret}"
                val resId = appContext.resources.getIdentifier(resName, "raw", appContext.packageName)
                if (resId != 0) {
                    perStringRes[s].add(anchorFret to resId)
                    totalPerStringFound++
                }
            }
        }

        val sharedRes = mutableListOf<Pair<Int, Int>>()
        var allSharedFound = true
        for ((midi, rawName) in SHARED_SAMPLE_ANCHORS) {
            val resId = appContext.resources.getIdentifier(rawName, "raw", appContext.packageName)
            if (resId == 0) {
                allSharedFound = false
            } else {
                sharedRes.add(midi to resId)
            }
        }

        val hasFullPerString = perStringRes.all { it.isNotEmpty() }
        if (!hasFullPerString && !allSharedFound) {
            return AudioSourceMode.PHYSICAL_SYNTH
        }

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val pool = SoundPool.Builder()
            .setMaxStreams(16)
            .setAudioAttributes(attrs)
            .build()

        if (hasFullPerString && totalPerStringFound > 0) {
            for (s in 0 until GuitarTheory.STRING_COUNT) {
                for ((anchorFret, resId) in perStringRes[s]) {
                    perStringAnchors[s][anchorFret] = pool.load(appContext, resId, 1)
                }
            }
            soundPool = pool
            return AudioSourceMode.PER_STRING_SAMPLES
        }

        for ((midi, resId) in sharedRes) {
            sharedAnchorMap[midi] = pool.load(appContext, resId, 1)
        }
        soundPool = pool
        return AudioSourceMode.SHARED_SAMPLES
    }

    private fun pregenerateAllFretNotesAsync() {
        engineScope.launch {
            val allCoords = buildList {
                for (s in 0 until GuitarTheory.STRING_COUNT) {
                    for (f in 0..GuitarTheory.MAX_FRET) {
                        add(s to f)
                    }
                }
            }
            allCoords.map { (s, f) ->
                async {
                    if (!isReleased.get()) {
                        val key = bufferKey(s, f)
                        synthBuffers.computeIfAbsent(key) { synthesizeAcousticStringNote(s, f) }
                    }
                }
            }.awaitAll()
        }
    }

    /**
     * Plucks a single note on [stringIndex] (0 = 6th string E2, 5 = 1st string E4) at [fret] (0..15).
     * Enforces single-string mutual exclusion with pop-free fadeout and cross-string polyphony.
     */
    fun pluck(stringIndex: Int, fret: Int, baseVolume: Float = 0.92f) {
        if (isReleased.get()) return
        val s = stringIndex.coerceIn(0, GuitarTheory.STRING_COUNT - 1)
        val f = fret.coerceIn(0, GuitarTheory.MAX_FRET)
        val midi = GuitarTheory.midiFor(s, f)
        // ±5% micro-random velocity dynamics for natural human touch
        val velocityFactor = 0.95f + Random.nextFloat() * 0.10f
        val gain = (baseVolume * velocityFactor).coerceIn(0.1f, 1.0f)

        when (audioSourceMode) {
            AudioSourceMode.PER_STRING_SAMPLES -> playPerStringSample(s, f, gain)
            AudioSourceMode.SHARED_SAMPLES -> playSharedSample(s, midi, gain)
            AudioSourceMode.PHYSICAL_SYNTH -> {
                val key = bufferKey(s, f)
                val buffer = synthBuffers.computeIfAbsent(key) { synthesizeAcousticStringNote(s, f) }
                voices[s].trigger(buffer, gain)
            }
        }
    }

    fun playChordStrum(coords: List<FretCoord>, strumDelayMs: Long = 38L, volume: Float = 0.86f) {
        if (isReleased.get()) return
        engineScope.launch {
            coords.forEachIndexed { index, coord ->
                if (isReleased.get()) return@launch
                if (index > 0) delay(strumDelayMs)
                pluck(coord.stringIndex, coord.fret, baseVolume = volume)
            }
        }
    }

    fun playMetronomeClick(accent: Boolean) {
        if (isReleased.get()) return
        val buf = if (accent) accentClickBuffer else normalClickBuffer
        metronomeVoice.trigger(buf, if (accent) 0.55f else 0.38f)
    }

    private fun playPerStringSample(stringIndex: Int, fret: Int, gain: Float) {
        val anchors = perStringAnchors[stringIndex]
        val nearestFret = anchors.keys.minByOrNull { abs(it - fret) } ?: return
        val soundId = anchors[nearestFret] ?: return
        val semitoneDiff = fret - nearestFret
        playSoundPoolStream(stringIndex, soundId, semitoneDiff, gain)
    }

    private fun playSharedSample(stringIndex: Int, midi: Int, gain: Float) {
        val nearestAnchor = sharedAnchorMap.keys.minByOrNull { abs(it - midi) } ?: return
        val soundId = sharedAnchorMap[nearestAnchor] ?: return
        val semitoneDiff = midi - nearestAnchor
        playSoundPoolStream(stringIndex, soundId, semitoneDiff, gain)
    }

    private fun playSoundPoolStream(stringIndex: Int, soundId: Int, semitoneDiff: Int, gain: Float) {
        val pool = soundPool ?: return
        val previousStreamId = activeStringStreams[stringIndex]
        if (previousStreamId != 0) {
            engineScope.launch {
                pool.setVolume(previousStreamId, 0.25f, 0.25f)
                delay(10)
                pool.stop(previousStreamId)
            }
        }

        val playbackRate = 2.0.pow(semitoneDiff / 12.0).toFloat().coerceIn(0.5f, 2.0f)
        val newStreamId = pool.play(soundId, gain, gain, 1, 0, playbackRate)
        if (newStreamId != 0) {
            activeStringStreams[stringIndex] = newStreamId
        }
    }

    private fun startAudioMixer() {
        val minBufBytes = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(CHUNK_SAMPLES * 2)

        val bufferBytes = (minBufBytes * 2).coerceAtLeast(CHUNK_SAMPLES * 4)

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        val track = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

        audioTrack = track
        mixerRunning.set(true)

        val thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val mixFloat = FloatArray(CHUNK_SAMPLES)
            val outPcm = ShortArray(CHUNK_SAMPLES)

            try {
                track.play()
                while (mixerRunning.get() && !isReleased.get()) {
                    mixFloat.fill(0f)

                    for (s in 0 until GuitarTheory.STRING_COUNT) {
                        voices[s].mixInto(mixFloat)
                    }
                    metronomeVoice.mixInto(mixFloat)

                    for (i in 0 until CHUNK_SAMPLES) {
                        val limited = tanh((mixFloat[i] * 0.78f).toDouble()).toFloat()
                        outPcm[i] = (limited * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                    }

                    track.write(outPcm, 0, CHUNK_SAMPLES, AudioTrack.WRITE_BLOCKING)
                }
            } catch (_: IllegalStateException) {
                // Track released cleanly
            }
        }, "FretEar-AudioMixer")

        thread.isDaemon = true
        thread.start()
        mixerThread = thread
    }

    fun release() {
        if (!isReleased.compareAndSet(false, true)) return
        mixerRunning.set(false)
        engineScope.cancel()
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Throwable) {
            // Safe cleanup
        }
        audioTrack = null
        try {
            mixerThread?.join(200)
        } catch (_: InterruptedException) {
            // Ignore
        }
        mixerThread = null
        soundPool?.release()
        soundPool = null
        synthBuffers.clear()
    }

    private class StringVoice {
        private val lock = Any()
        private var activeBuffer: FloatArray? = null
        private var activePos: Int = 0
        private var activeGain: Float = 1f

        private var fadingBuffer: FloatArray? = null
        private var fadingPos: Int = 0
        private var fadingGain: Float = 0f
        private var fadeRemaining: Int = 0

        fun trigger(newBuffer: FloatArray, gain: Float) {
            synchronized(lock) {
                if (activeBuffer != null && activePos < (activeBuffer?.size ?: 0)) {
                    fadingBuffer = activeBuffer
                    fadingPos = activePos
                    fadingGain = activeGain
                    fadeRemaining = FADE_OUT_SAMPLES
                }
                activeBuffer = newBuffer
                activePos = 0
                activeGain = gain
            }
        }

        fun mixInto(dest: FloatArray) {
            synchronized(lock) {
                val cur = activeBuffer
                if (cur != null) {
                    val len = cur.size
                    val g = activeGain
                    var pos = activePos
                    var i = 0
                    while (i < dest.size && pos < len) {
                        dest[i] += cur[pos] * g
                        pos++
                        i++
                    }
                    activePos = pos
                    if (pos >= len) {
                        activeBuffer = null
                    }
                }

                val fade = fadingBuffer
                if (fade != null && fadeRemaining > 0) {
                    val len = fade.size
                    val g = fadingGain
                    var pos = fadingPos
                    var rem = fadeRemaining
                    var i = 0
                    while (i < dest.size && pos < len && rem > 0) {
                        val env = rem.toFloat() / FADE_OUT_SAMPLES.toFloat()
                        dest[i] += fade[pos] * g * env
                        pos++
                        rem--
                        i++
                    }
                    fadingPos = pos
                    fadeRemaining = rem
                    if (rem <= 0 || pos >= len) {
                        fadingBuffer = null
                        fadeRemaining = 0
                    }
                }
            }
        }
    }

    companion object {
        private const val SAMPLE_RATE = 44100
        private const val CHUNK_SAMPLES = 256
        private const val FADE_OUT_SAMPLES = 360
        private const val MIN_MIDI = 40
        private const val MAX_MIDI = 79

        private val PER_STRING_ANCHOR_FRETS = intArrayOf(0, 3, 6, 9, 12, 15)

        private val SHARED_SAMPLE_ANCHORS: List<Pair<Int, String>> = listOf(
            40 to "guitar_e2",
            43 to "guitar_g2",
            46 to "guitar_as2",
            49 to "guitar_cs3",
            52 to "guitar_e3",
            55 to "guitar_g3",
            58 to "guitar_as3",
            61 to "guitar_cs4",
            64 to "guitar_e4",
            67 to "guitar_g4",
            70 to "guitar_as4",
            73 to "guitar_cs5",
            76 to "guitar_e5"
        )

        private fun bufferKey(stringIndex: Int, fret: Int): Int = (stringIndex shl 5) or fret

        /**
         * Per-(string, fret) physical modeling acoustic Karplus-Strong synthesis.
         * Differentiates string gauge/winding (6/5/4 phosphor bronze vs 3/2/1 plain steel)
         * AND vibrating string length (higher frets sound rounder, warmer, and thicker than
         * the exact same pitch played open on a thinner string).
         */
        private fun synthesizeAcousticStringNote(stringIndex: Int, fret: Int): FloatArray {
            val midi = GuitarTheory.midiFor(stringIndex, fret)
            val freq = GuitarTheory.frequencyForMidi(midi)

            // Normalized physical traits
            val stringGauge = 1f - (stringIndex.toFloat() / 5f) // 1.0 = thickest 6th string, 0.0 = thinnest 1st string
            val isWound = stringIndex <= 2
            val fretRatio = (fret.toFloat() / GuitarTheory.MAX_FRET.toFloat()).coerceIn(0f, 1f)
            val pitchRatio = ((midi - MIN_MIDI).toFloat() / (MAX_MIDI - MIN_MIDI).toFloat()).coerceIn(0f, 1f)

            // Higher frets have slightly shorter sustain; thicker bass strings sustain longer
            val durationSec = (2.10f - pitchRatio * 0.55f - fretRatio * 0.22f + stringGauge * 0.18f)
                .coerceIn(1.15f, 2.35f)
            val totalSamples = (SAMPLE_RATE * durationSec).toInt()

            // Exact fractional delay compensating for the 2-tap averaging filter's exact group delay:
            // y[n] = (1 - b) * x[n] + b * x[n-1] has exact constant group delay = b samples.
            // Warmer (higher b) on thick wound strings and high frets; brighter (lower b) on open plain steel!
            val filterWeightB = (0.36f + stringGauge * 0.14f + fretRatio * 0.12f).coerceIn(0.32f, 0.58f)
            val exactPeriod = SAMPLE_RATE.toDouble() / freq
            val delaySamples = (exactPeriod - filterWeightB).coerceAtLeast(2.0)
            val intDelay = floor(delaySamples).toInt()
            val frac = (delaySamples - intDelay).toFloat()

            val ringSize = intDelay + 4
            val ring = FloatArray(ringSize)

            // Seeded per-(string, fret) noise for consistent timbre
            val rng = Random((stringIndex + 1) * 13397 + fret * 977 + midi * 31)
            val rawNoise = FloatArray(ringSize) { (rng.nextFloat() * 2f - 1f) }

            // Excitation warmth: thick wound strings + high frets have warmer, rounder pluck excitation
            val exciteLp = (0.28f + stringGauge * 0.34f + fretRatio * 0.22f).coerceIn(0.22f, 0.82f)
            var prevExcite = 0f
            for (i in 0 until ringSize) {
                prevExcite = prevExcite * exciteLp + rawNoise[i] * (1f - exciteLp)
                rawNoise[i] = prevExcite
            }

            // Physical pick position relative to the remaining vibrating string length!
            // As you fret higher up the neck, the soundhole pluck point sits proportionally closer to
            // the middle of the remaining string -> warmer, fuller fundamental, fewer brittle bridge highs!
            val remainingLengthRatio = 2.0.pow(-fret / 12.0)
            val relativePluckPos = (0.17 / remainingLengthRatio).coerceIn(0.16, 0.44)
            val pickOffset = (intDelay * relativePluckPos).toInt().coerceIn(1, (intDelay - 1).coerceAtLeast(1))
            val combDepth = if (isWound) 0.58f else 0.72f

            var dcSum = 0f
            for (i in 0 until ringSize) {
                val comb = rawNoise[i] - combDepth * rawNoise[(i - pickOffset + ringSize) % ringSize]
                ring[i] = comb
                dcSum += comb
            }
            val dcMean = dcSum / ringSize
            for (i in 0 until ringSize) {
                ring[i] -= dcMean
            }

            var maxExcite = 0.001f
            for (v in ring) {
                val a = abs(v)
                if (a > maxExcite) maxExcite = a
            }
            for (i in 0 until ringSize) {
                ring[i] /= maxExcite
            }

            // String decay factor: wound strings + low frets sustain longer, high frets damp faster
            val decayFactor = (0.9966 - pitchRatio * 0.0030 - fretRatio * 0.0014 + stringGauge * 0.0008)
                .toFloat()
                .coerceIn(0.9905f, 0.9974f)

            // Spruce body resonance: deeper warm body focus on wound strings, airier upper body on plain steel
            val bodyFreq = if (isWound) 168.0 + stringIndex * 16.0 else 225.0 + (stringIndex - 3) * 28.0
            val bodyW = 2.0 * PI * bodyFreq / SAMPLE_RATE
            val bodyR = 0.982
            val a1 = (-2.0 * bodyR * cos(bodyW)).toFloat()
            val a2 = (bodyR * bodyR).toFloat()
            val bodyMix = if (isWound) 0.022f else 0.013f
            var bY1 = 0f
            var bY2 = 0f

            // Pick transient brightness: crisper high ping on thin plain steel strings, softer thump on wound strings
            val pickFreq = if (isWound) 1850.0 else 2950.0
            val pickAmp = (if (isWound) 0.085f else 0.145f) * (1f - fretRatio * 0.35f)

            val output = FloatArray(totalSamples)
            var writeIdx = 0
            var prevDelayed = 0f
            val attackSamples = (SAMPLE_RATE * (0.0010 + stringGauge * 0.0008)).toInt().coerceAtLeast(1)
            val tailFadeStart = (totalSamples * 0.85f).toInt()
            val tailFadeLen = (totalSamples - tailFadeStart).coerceAtLeast(1)

            for (n in 0 until totalSamples) {
                val readIdx0 = (writeIdx - intDelay + ringSize) % ringSize
                val readIdx1 = (readIdx0 - 1 + ringSize) % ringSize
                val delayed = ring[readIdx0] * (1f - frac) + ring[readIdx1] * frac

                val filtered = decayFactor * (delayed * (1f - filterWeightB) + prevDelayed * filterWeightB)
                prevDelayed = delayed
                ring[writeIdx] = filtered
                writeIdx = (writeIdx + 1) % ringSize

                val bodyOut = (filtered - a1 * bY1 - a2 * bY2).coerceIn(-4f, 4f)
                bY2 = bY1
                bY1 = bodyOut

                val pickTransient = if (n < 96) {
                    val env = exp(-n / 20.0).toFloat()
                    sin(2.0 * PI * pickFreq * n / SAMPLE_RATE).toFloat() * env * pickAmp
                } else {
                    0f
                }

                var sample = filtered * 0.88f + bodyOut * bodyMix + pickTransient

                if (n < attackSamples) {
                    sample *= (n.toFloat() / attackSamples.toFloat())
                }
                if (n >= tailFadeStart) {
                    val t = (n - tailFadeStart).toFloat() / tailFadeLen.toFloat()
                    sample *= (1f - t) * (1f - t)
                }

                output[n] = sample
            }

            var peak = 0.001f
            for (v in output) {
                val a = abs(v)
                if (a > peak) peak = a
            }
            val normScale = 0.90f / peak
            for (i in 0 until totalSamples) {
                output[i] *= normScale
            }

            return output
        }

        private fun synthesizeWoodClick(accent: Boolean): FloatArray {
            val samples = (SAMPLE_RATE * 0.032).toInt()
            val baseFreq = if (accent) 1320.0 else 880.0
            val overtone = if (accent) 2680.0 else 1790.0
            return FloatArray(samples) { n ->
                val t = n.toDouble() / SAMPLE_RATE
                val env = exp(-t * 135.0)
                val attack = if (n < 24) n / 24.0 else 1.0
                val wave = sin(2.0 * PI * baseFreq * t) * 0.72 + sin(2.0 * PI * overtone * t) * 0.28
                (wave * env * attack).toFloat()
            }
        }
    }
}
