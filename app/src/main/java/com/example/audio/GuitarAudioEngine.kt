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

/**
 * =========================================================================================
 * FretEar Studio 独立吉他音频引擎 (GuitarAudioEngine)
 * =========================================================================================
 *
 * 【如何无缝升级为真实民谣钢弦采样（零代码改动）】
 * 1. 准备 13 个按“小三度（每 3 个半音）”录制的原声民谣钢弦吉他单音采样文件（推荐 OGG Vorbis，
 *    44.1kHz，单声道或立体声，单音时长 2~3 秒，起音紧贴 0ms 无静音前导）。
 * 2. 将它们严格按以下文件名放入 `app/src/main/res/raw/` 目录：
 *      - guitar_e2.ogg   (MIDI 40 · 6弦空弦 E2)
 *      - guitar_g2.ogg   (MIDI 43 · 6弦3品 G2)
 *      - guitar_as2.ogg  (MIDI 46 · 5弦1品 A#2)
 *      - guitar_cs3.ogg  (MIDI 49 · 5弦4品 C#3)
 *      - guitar_e3.ogg   (MIDI 52 · 4弦2品 E3)
 *      - guitar_g3.ogg   (MIDI 55 · 3弦空弦 G3)
 *      - guitar_as3.ogg  (MIDI 58 · 3弦3品 A#3)
 *      - guitar_cs4.ogg  (MIDI 61 · 2弦2品 C#4)
 *      - guitar_e4.ogg   (MIDI 64 · 1弦空弦 E4)
 *      - guitar_g4.ogg   (MIDI 67 · 1弦3品 G4)
 *      - guitar_as4.ogg  (MIDI 70 · 1弦6品 A#4)
 *      - guitar_cs5.ogg  (MIDI 73 · 1弦9品 C#5)
 *      - guitar_e5.ogg   (MIDI 76 · 1弦12品 E5)
 * 3. 重新编译运行后，引擎会在初始化时自动扫描 `res/raw/`：
 *    - 检测到采样文件存在时：自动启用 SoundPool 加载并在 ±1 半音范围内通过 `rate` 精准变调播放。
 *    - 若 `res/raw/` 尚未放入采样文件：自动启用内置的高精度分数延迟 Karplus-Strong 物理建模合成引擎，
 *      搭配 6 通道独立混音 AudioTrack，保证 E2–G5 全指板高音绝对音准与真吉他共鸣手感。
 * =========================================================================================
 */
class GuitarAudioEngine(context: Context) {

    private val appContext = context.applicationContext
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val isReleased = AtomicBoolean(false)

    // --- Real-sample SoundPool path ---
    private var soundPool: SoundPool? = null
    private val sampleAnchorMap = linkedMapOf<Int, Int>() // anchorMidi -> soundId
    private val activeStringStreams = IntArray(GuitarTheory.STRING_COUNT) { 0 }
    @Volatile
    var isUsingRealSamples: Boolean = false
        private set

    // --- High-precision Karplus-Strong synthesis + 6-channel AudioTrack mixer ---
    private val synthBuffers = ConcurrentHashMap<Int, FloatArray>()
    private val voices = Array(GuitarTheory.STRING_COUNT) { StringVoice() }
    private val metronomeVoice = StringVoice()
    private val accentClickBuffer: FloatArray = synthesizeWoodClick(accent = true)
    private val normalClickBuffer: FloatArray = synthesizeWoodClick(accent = false)

    private var audioTrack: AudioTrack? = null
    private var mixerThread: Thread? = null
    private val mixerRunning = AtomicBoolean(false)

    init {
        val loadedSamples = tryLoadRealSamples()
        isUsingRealSamples = loadedSamples
        startAudioMixer()
        if (!loadedSamples) {
            pregenerateAllGuitarNotesAsync()
        }
    }

    /**
     * Scans `res/raw/` for minor-third real acoustic samples.
     * Returns true if all 13 anchor samples are present and loaded into SoundPool.
     */
    private fun tryLoadRealSamples(): Boolean {
        val resIds = mutableListOf<Pair<Int, Int>>()
        for ((midi, rawName) in SAMPLE_ANCHORS) {
            val resId = appContext.resources.getIdentifier(rawName, "raw", appContext.packageName)
            if (resId == 0) {
                return false
            }
            resIds.add(midi to resId)
        }

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val pool = SoundPool.Builder()
            .setMaxStreams(16)
            .setAudioAttributes(attrs)
            .build()

        for ((midi, resId) in resIds) {
            val soundId = pool.load(appContext, resId, 1)
            sampleAnchorMap[midi] = soundId
        }
        soundPool = pool
        return sampleAnchorMap.size == SAMPLE_ANCHORS.size
    }

    private fun pregenerateAllGuitarNotesAsync() {
        engineScope.launch {
            val allMidis = (MIN_MIDI..MAX_MIDI).toList()
            allMidis.map { midi ->
                async {
                    if (!isReleased.get()) {
                        synthBuffers.computeIfAbsent(midi) { synthesizeAcousticNote(it) }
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
        val midi = GuitarTheory.midiFor(s, fret.coerceIn(0, GuitarTheory.MAX_FRET))
        // ±5% micro-random velocity dynamics for natural human touch
        val velocityFactor = 0.95f + Random.nextFloat() * 0.10f
        val gain = (baseVolume * velocityFactor).coerceIn(0.1f, 1.0f)

        if (isUsingRealSamples) {
            playSampledNote(s, midi, gain)
        } else {
            val buffer = synthBuffers.computeIfAbsent(midi) { synthesizeAcousticNote(it) }
            voices[s].trigger(buffer, gain)
        }
    }

    /**
     * Plays a multi-string chord with natural acoustic downstroke strum spacing.
     */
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

    /**
     * Triggers the built-in crisp woodblock metronome click.
     */
    fun playMetronomeClick(accent: Boolean) {
        if (isReleased.get()) return
        val buf = if (accent) accentClickBuffer else normalClickBuffer
        metronomeVoice.trigger(buf, if (accent) 0.55f else 0.38f)
    }

    private fun playSampledNote(stringIndex: Int, midi: Int, gain: Float) {
        val pool = soundPool ?: return
        val nearestAnchor = sampleAnchorMap.keys.minByOrNull { abs(it - midi) } ?: return
        val soundId = sampleAnchorMap[nearestAnchor] ?: return

        // Single-string mutual exclusion: smoothly attenuate & stop prior stream on this string
        val previousStreamId = activeStringStreams[stringIndex]
        if (previousStreamId != 0) {
            engineScope.launch {
                pool.setVolume(previousStreamId, 0.25f, 0.25f)
                delay(10)
                pool.stop(previousStreamId)
            }
        }

        val semitoneDiff = midi - nearestAnchor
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

                    // Mix 6 independent guitar string channels (polyphonic across strings)
                    for (s in 0 until GuitarTheory.STRING_COUNT) {
                        voices[s].mixInto(mixFloat)
                    }
                    // Mix metronome channel
                    metronomeVoice.mixInto(mixFloat)

                    // Soft saturation limiting so 5-6 string chords remain warm and distortion-free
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

    /**
     * Single-string voice with pop-free 8ms crossfade when re-triggered on the same string.
     */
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
        private const val CHUNK_SAMPLES = 256 // ~5.8ms per mix block for ultra-low latency
        private const val FADE_OUT_SAMPLES = 360 // ~8.2ms pop-free same-string damping
        private const val MIN_MIDI = 40 // E2
        private const val MAX_MIDI = 79 // G5 (1st string 15th fret)

        private val SAMPLE_ANCHORS: List<Pair<Int, String>> = listOf(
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

        /**
         * High-precision fractional-delay Karplus-Strong acoustic guitar synthesis.
         * Uses linear-interpolated fractional delay minus the 0.5-sample averaging filter
         * group delay so every pitch from E2 (82.41Hz) to G5 (783.99Hz) stays exact in tune.
         */
        private fun synthesizeAcousticNote(midi: Int): FloatArray {
            val freq = GuitarTheory.frequencyForMidi(midi)
            // Longer sustain on warm bass strings, crisper natural decay on high treble strings
            val pitchRatio = ((midi - MIN_MIDI).toFloat() / (MAX_MIDI - MIN_MIDI).toFloat()).coerceIn(0f, 1f)
            val durationSec = 2.15f - pitchRatio * 0.70f
            val totalSamples = (SAMPLE_RATE * durationSec).toInt()

            val exactPeriod = SAMPLE_RATE.toDouble() / freq
            // 2-tap averaging filter y[n] = 0.5*(x[n] + x[n-1]) has exact 0.5-sample group delay
            val delaySamples = (exactPeriod - 0.5).coerceAtLeast(2.0)
            val intDelay = floor(delaySamples).toInt()
            val frac = (delaySamples - intDelay).toFloat()

            val ringSize = intDelay + 4
            val ring = FloatArray(ringSize)

            // Seeded deterministic noise for consistent clean timbre + pick-position comb filter
            val rng = Random(midi * 7919 + 31)
            val rawNoise = FloatArray(ringSize) { (rng.nextFloat() * 2f - 1f) }

            // Low-pass shape excitation noise (warmer on wound bass strings, brighter on plain steel)
            val lpCoeff = 0.48f - pitchRatio * 0.22f
            var prevExcite = 0f
            for (i in 0 until ringSize) {
                prevExcite = prevExcite * lpCoeff + rawNoise[i] * (1f - lpCoeff)
                rawNoise[i] = prevExcite
            }

            // Pick-position comb filter (~18% along string length near acoustic soundhole)
            val pickOffset = (intDelay * 0.18).toInt().coerceIn(1, (intDelay - 1).coerceAtLeast(1))
            var dcSum = 0f
            for (i in 0 until ringSize) {
                val comb = rawNoise[i] - 0.65f * rawNoise[(i - pickOffset + ringSize) % ringSize]
                ring[i] = comb
                dcSum += comb
            }
            val dcMean = dcSum / ringSize
            for (i in 0 until ringSize) {
                ring[i] -= dcMean
            }

            // Normalize excitation peak
            var maxExcite = 0.001f
            for (v in ring) {
                val a = abs(v)
                if (a > maxExcite) maxExcite = a
            }
            for (i in 0 until ringSize) {
                ring[i] /= maxExcite
            }

            // Frequency-dependent string damping for realistic acoustic sustain
            val decayFactor = (0.9968 - pitchRatio * 0.0038).toFloat()
            val brightnessBlend = (0.50f - pitchRatio * 0.08f) // slight extra shimmer on upper frets

            // Acoustic spruce top body resonance filter (~185 Hz gentle warmth)
            val bodyFreq = 185.0
            val bodyW = 2.0 * PI * bodyFreq / SAMPLE_RATE
            val bodyR = 0.985
            val a1 = (-2.0 * bodyR * cos(bodyW)).toFloat()
            val a2 = (bodyR * bodyR).toFloat()
            var bY1 = 0f
            var bY2 = 0f

            val output = FloatArray(totalSamples)
            var writeIdx = 0
            var prevDelayed = 0f
            val attackSamples = (SAMPLE_RATE * 0.0012).toInt().coerceAtLeast(1)
            val tailFadeStart = (totalSamples * 0.85f).toInt()
            val tailFadeLen = (totalSamples - tailFadeStart).coerceAtLeast(1)

            for (n in 0 until totalSamples) {
                val readIdx0 = (writeIdx - intDelay + ringSize) % ringSize
                val readIdx1 = (readIdx0 - 1 + ringSize) % ringSize
                val delayed = ring[readIdx0] * (1f - frac) + ring[readIdx1] * frac

                val filtered = decayFactor * (delayed * (1f - brightnessBlend) + prevDelayed * brightnessBlend)
                prevDelayed = delayed
                ring[writeIdx] = filtered
                writeIdx = (writeIdx + 1) % ringSize

                // Acoustic body resonator subtle blend
                val bodyOut = (filtered - a1 * bY1 - a2 * bY2).coerceIn(-4f, 4f)
                bY2 = bY1
                bY1 = bodyOut

                // Subtle pick click transient in first 2ms
                val pickTransient = if (n < 90) {
                    val env = exp(-n / 22.0).toFloat()
                    sin(2.0 * PI * 2400.0 * n / SAMPLE_RATE).toFloat() * env * 0.12f
                } else {
                    0f
                }

                var sample = filtered * 0.88f + bodyOut * 0.018f + pickTransient

                // Soft attack & release envelopes to guarantee zero pops
                if (n < attackSamples) {
                    sample *= (n.toFloat() / attackSamples.toFloat())
                }
                if (n >= tailFadeStart) {
                    val t = (n - tailFadeStart).toFloat() / tailFadeLen.toFloat()
                    sample *= (1f - t) * (1f - t)
                }

                output[n] = sample
            }

            // Peak normalize output to consistent loudness across strings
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

        /**
         * Crisp studio woodblock metronome click (30ms).
         */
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
