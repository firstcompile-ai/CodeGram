package com.codegram.android.runtime

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

enum class JarvisVoiceGender(val label: String) {
    MALE("Male"),
    FEMALE("Female"),
    NEUTRAL("Neutral")
}

enum class JarvisUserGender(val id: String, val label: String, val promptRule: String) {
    UNSPECIFIED("unspecified", "Prefer not to say", "Address the user neutrally and respectfully."),
    MALE("male", "Male", "The user is male; use natural masculine Hindi/Hinglish pronouns/verbs when addressing them (e.g., 'aap kaise ho', 'kar rahe ho')."),
    FEMALE("female", "Female", "The user is female; use natural feminine Hindi/Hinglish pronouns/verbs when addressing them (e.g., 'aap kaisi ho', 'kar rahi ho').");

    companion object {
        fun fromId(raw: String?): JarvisUserGender =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: UNSPECIFIED
    }
}

enum class JarvisGender(
    val id: String,
    val label: String,
    val defaultVoice: JarvisVoicePreset,
    val selfGrammarRule: String
) {
    MALE(
        id = "male",
        label = "Male",
        defaultVoice = JarvisVoicePreset.CHARON,
        selfGrammarRule = "SELF-GENDER LOCK (MALE): Always speak about yourself strictly using MALE Hindi/Hinglish grammar — e.g. 'Main aapki kya madad kar sakta hoon', 'Main check kar raha hoon', 'Maine kar diya'. NEVER switch to feminine self-verbs like 'sakti' or 'rahi'."
    ),
    FEMALE(
        id = "female",
        label = "Female",
        defaultVoice = JarvisVoicePreset.AOEDE,
        selfGrammarRule = "SELF-GENDER LOCK (FEMALE): Always speak about yourself strictly using FEMALE Hindi/Hinglish grammar — e.g. 'Main aapki kya madad kar sakti hoon', 'Main check kar rahi hoon', 'Maine bhej diya'. NEVER switch to masculine self-verbs like 'sakta' or 'raha'."
    );

    companion object {
        fun fromId(raw: String?): JarvisGender =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: MALE
    }
}

enum class JarvisVoiceTab(val label: String) {
    MALE("Male"),
    FEMALE("Female"),
    ALL("All")
}

object JarvisVoiceCatalog {
    private val FEMALE_NAMES = setOf(
        "Achernar", "Aoede", "Autonoe", "Callirrhoe", "Despina", "Erinome", "Gacrux",
        "Kore", "Laomedeia", "Leda", "Pulcherrima", "Sulafat", "Vindemiatrix", "Zephyr"
    )
    private val MALE_NAMES = setOf(
        "Achird", "Algenib", "Algieba", "Alnilam", "Charon", "Enceladus", "Fenrir",
        "Iapetus", "Orus", "Puck", "Rasalgethi", "Sadachbia", "Sadaltager", "Schedar", "Umbriel"
    )

    fun genderOf(voice: JarvisVoicePreset): JarvisVoiceGender = when (voice.voiceName) {
        in FEMALE_NAMES -> JarvisVoiceGender.FEMALE
        in MALE_NAMES -> JarvisVoiceGender.MALE
        else -> JarvisVoiceGender.NEUTRAL
    }

    fun filterVoices(
        tab: JarvisVoiceTab,
        query: String = "",
        group: JarvisVoiceStyleGroup = JarvisVoiceStyleGroup.ALL
    ): List<JarvisVoicePreset> {
        val q = query.trim().lowercase(Locale.US)
        return JarvisVoicePreset.entries.filter { v ->
            val genderOk = when (tab) {
                JarvisVoiceTab.ALL -> true
                JarvisVoiceTab.MALE -> genderOf(v) == JarvisVoiceGender.MALE
                JarvisVoiceTab.FEMALE -> genderOf(v) == JarvisVoiceGender.FEMALE
            }
            val groupOk = group == JarvisVoiceStyleGroup.ALL || v.style.contains(group.label, ignoreCase = true)
            val queryOk = q.isEmpty() || v.voiceName.lowercase(Locale.US).contains(q) || v.style.lowercase(Locale.US).contains(q)
            genderOk && groupOk && queryOk
        }
    }
}

enum class JarvisDuplexMode(val id: String, val label: String, val subtitle: String) {
    AUTO("auto", "Auto Smart", "Pure Full-Duplex on Headset/BT, Echo-Safe on Speaker"),
    PURE_HEADSET("pure", "Pure Full-Duplex", "Maximum overlap sensitivity for earbuds/Bluetooth"),
    ECHO_SAFE("echo_safe", "Echo-Safe Duplex", "Guards against loudspeaker self-interruption");

    companion object {
        fun fromId(raw: String?): JarvisDuplexMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

enum class JarvisReactionLevel(val id: String, val label: String, val rule: String) {
    NATURAL("natural", "Natural Balanced", "Express organic human voice reactions (gentle thoughtful murmurs, warm empathy, light chuckles, soft active-listening cues) naturally without over-acting or using scripted catchphrases."),
    EXPRESSIVE("expressive", "Expressive Rich", "Bring lively warm energy, natural laughs, bright excitement on wins, and deeply gentle reassurance on setbacks without forced scripts."),
    MINIMAL("minimal", "Minimal Pro", "Keep reactions rare and understated, focusing mainly on calm, crisp spoken clarity.");

    companion object {
        fun fromId(raw: String?): JarvisReactionLevel =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: NATURAL
    }
}

enum class JarvisOrbStyle(val id: String, val label: String) {
    AURORA_CORE("aurora", "Aurora Core"),
    GLASS_LIQUID("glass", "Glass Liquid"),
    MINIMAL_RING("ring", "Minimal Ring"),
    HUD_PULSE("hud", "HUD Pulse"),
    CLAY_3D("clay_3d", "3D Clay");

    companion object {
        fun fromId(raw: String?): JarvisOrbStyle =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: AURORA_CORE
    }
}

enum class JarvisSphereSize(val id: String, val label: String, val dpValue: Int) {
    SMALL("small", "Small", 50),
    MEDIUM("medium", "Medium", 58),
    LARGE("large", "Large", 68);

    companion object {
        fun fromId(raw: String?): JarvisSphereSize =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: MEDIUM
    }
}

enum class JarvisCaptionSize(val id: String, val label: String, val spValue: Float) {
    SMALL("small", "Small", 12.5f),
    NORMAL("normal", "Normal", 13.5f),
    LARGE("large", "Large", 15.5f);

    companion object {
        fun fromId(raw: String?): JarvisCaptionSize =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: NORMAL
    }
}

enum class JarvisAnimIntensity(val id: String, val label: String) {
    FULL("full", "Full"),
    CALM("calm", "Calm"),
    MINIMAL("minimal", "Minimal");

    companion object {
        fun fromId(raw: String?): JarvisAnimIntensity =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: FULL
    }
}

enum class JarvisHumanVoiceVibe(val id: String, val label: String, val subtitle: String, val rule: String) {
    NATURAL_HUMAN("natural", "Natural Human", "Warm, lively, natural rhythm & subtle empathy", "Sound like a warm, lively, emotionally intelligent human talking live in Hinglish: short 1-3 sentence turns, natural rhythm, light empathy and occasional subtle humor."),
    TONY_PARTNER("jarvis", "Calm Partner", "Composed, confident, witty Jarvis vibe", "Sound composed, razor-sharp, confident, and quietly witty with zero wasted words."),
    CODING_BUDDY("buddy", "Coding Buddy", "High-energy casual friend ('bhai/yaar')", "Sound like an excited close coding buddy using warm casual Hinglish ('bhai', 'yaar') with crisp energy."),
    CALM_COACH("coach", "Calm Coach", "Soft, steady, unhurried reassuring tone", "Sound soft, steady, unhurried, and reassuring with gentle natural pacing.");

    companion object {
        fun fromId(raw: String?): JarvisHumanVoiceVibe =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: NATURAL_HUMAN
    }
}

enum class JarvisNoiseShieldMode(val id: String, val label: String, val subtitle: String, val baseFloorMultiplier: Float, val minRms: Float) {
    AGGRESSIVE("aggressive", "Aggressive", "Strong filter for traffic, fan, TV & crowd noise", 2.10f, 0.022f),
    BALANCED("balanced", "Balanced", "Clean daily filter preserving soft speech & consonants", 1.65f, 0.014f),
    ADAPTIVE("adaptive", "Adaptive", "Auto-tightens in loud rooms, relaxes in quiet rooms", 1.85f, 0.016f);

    companion object {
        fun fromId(raw: String?): JarvisNoiseShieldMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: BALANCED
    }
}

enum class JarvisHinglishRegister(val id: String, val label: String, val rule: String) {
    PROFESSIONAL_AAP("aap", "Professional (Aap)", "Use polite, respectful Hinglish with 'aap' (e.g., 'Ji, main abhi check kar raha hoon')."),
    FRIENDLY_BHAI("bhai", "Friendly (Bhai)", "Use natural warm Hinglish with 'bhai' / 'tum' like a sharp teammate."),
    EXECUTIVE_SHARP("exec", "Executive Sharp", "Use crisp, zero-fluff senior-engineer Hinglish straight to facts and next steps.");

    companion object {
        fun fromId(raw: String?): JarvisHinglishRegister =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: PROFESSIONAL_AAP
    }
}

enum class JarvisTechMixLevel(val id: String, val label: String, val rule: String) {
    LOW("low", "Simple", "Prefer everyday Hinglish words; keep jargon minimal."),
    BALANCED("balanced", "Balanced", "Use natural Hinglish with standard English dev terms like build, branch, error."),
    HIGH("high", "Pro Dev", "Use dense accurate engineering terms inside fluent Hinglish sentences.");

    companion object {
        fun fromId(raw: String?): JarvisTechMixLevel =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: BALANCED
    }
}

/**
 * Real-time lightweight Voice Activity Detection (VAD) + Noise Shield gate.
 * Filters fan/traffic/TV noise before sending PCM chunks to Gemini Live, with hangover frames
 * so word endings never clip and echo cooldown after Jarvis speaks.
 */
class JarvisVoiceActivityGate(
    @Volatile var mode: JarvisNoiseShieldMode = JarvisNoiseShieldMode.BALANCED,
    @Volatile var sensitivity: Float = 0.72f, // 0 = strictest, 1 = most sensitive
    @Volatile var baselineNoiseFloor: Float = 0.012f,
    @Volatile var echoCooldownMs: Long = 220L,
    @Volatile var hangoverMs: Long = DEFAULT_HANGOVER_MS
) {
    data class Decision(
        val allowTx: Boolean,
        val isSpeechFrame: Boolean,
        val noiseFloor: Float,
        val zeroCrossingRate: Float
    )

    @Volatile
    private var lastSpeechFrameMs: Long = 0L
    @Volatile
    private var lastSpeakingEndedMs: Long = 0L
    @Volatile
    private var wasSpeaking: Boolean = false
    @Volatile
    private var adaptiveFloor: Float = baselineNoiseFloor.coerceIn(0.004f, 0.12f)

    fun currentNoiseFloor(): Float = adaptiveFloor

    fun resetBaseline(floorRms: Float) {
        val safe = floorRms.coerceIn(0.004f, 0.12f)
        baselineNoiseFloor = safe
        adaptiveFloor = safe
    }

    fun evaluate(
        pcm16Le: ByteArray,
        length: Int,
        rms: Float,
        isJarvisSpeaking: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): Decision {
        if (wasSpeaking && !isJarvisSpeaking) {
            lastSpeakingEndedMs = nowMs
        }
        wasSpeaking = isJarvisSpeaking

        val zcr = JarvisVoiceprintFeatureExtractor.computeZeroCrossingRate(pcm16Le, length)
        val clampedSens = sensitivity.coerceIn(0f, 1f)
        // Higher sensitivity lowers threshold multiplier smoothly without choking quiet speech
        val multAdjustment = 1.25f - (clampedSens * 0.55f)
        val effectiveMinRms = mode.minRms * (1.20f - clampedSens * 0.45f)
        val snrThreshold = maxOf(effectiveMinRms, adaptiveFloor * mode.baseFloorMultiplier * multAdjustment)
        val inEchoCooldown = !isJarvisSpeaking && lastSpeakingEndedMs > 0L && (nowMs - lastSpeakingEndedMs) < echoCooldownMs
        // Wide speech ZCR band preserves consonants (s/sh/ch/t/f) and deep male vowels
        val speechBandOk = zcr in 0.004f..0.78f

        val isSpeech = !inEchoCooldown && rms >= snrThreshold && speechBandOk
        if (isSpeech) {
            lastSpeechFrameMs = nowMs
        } else if (!isJarvisSpeaking && rms > 0.001f) {
            // Track room noise slowly only during non-speech gaps
            val rate = if (mode == JarvisNoiseShieldMode.ADAPTIVE) 0.10f else 0.04f
            adaptiveFloor = (adaptiveFloor * (1f - rate) + rms * rate).coerceIn(0.003f, 0.10f)
        }

        // Keep local hangover tight (default 320ms) so it never doubles Gemini's server silenceDurationMs!
        val inHangover = lastSpeechFrameMs > 0L && (nowMs - lastSpeechFrameMs) <= hangoverMs.coerceIn(180L, 450L)
        val allowTx = isSpeech || inHangover
        return Decision(
            allowTx = allowTx,
            isSpeechFrame = isSpeech,
            noiseFloor = adaptiveFloor,
            zeroCrossingRate = zcr
        )
    }

    companion object {
        const val DEFAULT_HANGOVER_MS = 320L
        const val HANGOVER_MS = DEFAULT_HANGOVER_MS

        fun calibrateNoiseFloor(rmsSamples: List<Float>): Float {
            if (rmsSamples.isEmpty()) return 0.012f
            val sorted = rmsSamples.filter { it >= 0f }.sorted()
            if (sorted.isEmpty()) return 0.012f
            // 70th percentile avoids accidental spikes while reflecting actual room noise
            val idx = ((sorted.size - 1) * 0.70f).toInt().coerceIn(0, sorted.lastIndex)
            return sorted[idx].coerceIn(0.003f, 0.10f)
        }
    }
}

/**
 * Pure JVM FIFO pre-roll ring buffer (keeps last N PCM chunks while gated closed).
 * Flushed immediately when speech opens the gate so soft word onsets are NEVER clipped.
 */
class JarvisAudioPreRollBuffer(private val capacity: Int = 4) {
    private val safeCap = capacity.coerceIn(1, 8)
    private val queue = ArrayDeque<ByteArray>(safeCap)

    @Synchronized
    fun push(chunk: ByteArray, length: Int) {
        if (length <= 0) return
        if (queue.size >= safeCap) queue.removeFirst()
        queue.addLast(chunk.copyOf(length))
    }

    @Synchronized
    fun drainAll(): List<ByteArray> {
        if (queue.isEmpty()) return emptyList()
        val out = ArrayList<ByteArray>(queue.size)
        while (queue.isNotEmpty()) out += queue.removeFirst()
        return out
    }

    @Synchronized
    fun clear() {
        queue.clear()
    }

    @Synchronized
    fun size(): Int = queue.size
}

/**
 * Keeps Gemini Live's server-side `automaticActivityDetection` stream continuous by sending
 * clean digital zero-PCM silence instead of dropping packets!
 * - For the first [activeSilenceWindowMs] after speech ends, emit EVERY frame (zero VAD stall!).
 * - After the window completes, emit 1 keepalive silence frame every [idleKeepaliveIntervalMs].
 */
class JarvisSilenceKeepalivePolicy(
    private val activeSilenceWindowMs: Long = 1_800L,
    private val idleKeepaliveIntervalMs: Long = 250L
) {
    private var lastSpeechTxMs: Long = 0L
    private var lastSilenceTxMs: Long = 0L

    fun onSpeechSent(nowMs: Long) {
        lastSpeechTxMs = nowMs
        lastSilenceTxMs = nowMs
    }

    fun shouldEmitZeroSilence(nowMs: Long): Boolean {
        val elapsedSinceSpeech = if (lastSpeechTxMs > 0L) nowMs - lastSpeechTxMs else Long.MAX_VALUE
        if (elapsedSinceSpeech <= activeSilenceWindowMs) {
            lastSilenceTxMs = nowMs
            return true
        }
        if (lastSilenceTxMs == 0L || (nowMs - lastSilenceTxMs) >= idleKeepaliveIntervalMs) {
            lastSilenceTxMs = nowMs
            return true
        }
        return false
    }

    fun reset() {
        lastSpeechTxMs = 0L
        lastSilenceTxMs = 0L
    }
}

/**
 * 24-dim offline Multi-Feature MFCC DSP voiceprint engine (zero cloud, zero heavy ML SDKs, <1ms per chunk).
 * Note: Blocks casual/background voices & TV chatter noticeably better than basic energy filters;
 * NOT a bank-grade biometric lock or Google Voice Match.
 */
data class JarvisOwnerVoiceprint(
    val features: List<Float>,
    val sampleCount: Int,
    val enrolledAtMs: Long,
    val consistencyScore: Float = 1f
) {
    fun toJson(): String = JSONObject()
        .put("v", 2)
        .put("sampleCount", sampleCount)
        .put("enrolledAtMs", enrolledAtMs)
        .put("consistencyScore", consistencyScore.toDouble())
        .put("features", JSONArray(features.map { it.toDouble() }))
        .toString()

    companion object {
        const val DEFAULT_MATCH_THRESHOLD = 0.78f
        const val MIN_ENROLL_SAMPLES = 3
        const val RECOMMENDED_ENROLL_SAMPLES = 5
        const val MAX_ENROLL_SAMPLES = 5

        fun fromJson(raw: String): JarvisOwnerVoiceprint? = runCatching {
            if (raw.isBlank()) return null
            val o = JSONObject(raw)
            val arr = o.optJSONArray("features") ?: return null
            if (arr.length() != JarvisVoiceprintFeatureExtractor.FEATURE_DIM) return null
            val vec = List(arr.length()) { i -> arr.optDouble(i, 0.0).toFloat() }
            JarvisOwnerVoiceprint(
                features = vec,
                sampleCount = o.optInt("sampleCount", 0),
                enrolledAtMs = o.optLong("enrolledAtMs", 0L),
                consistencyScore = o.optDouble("consistencyScore", 1.0).toFloat().coerceIn(0f, 1f)
            )
        }.getOrNull()
    }
}

object JarvisVoiceprintFeatureExtractor {
    const val FEATURE_DIM = 24
    private const val NUM_MEL_BINS = 16
    private const val NUM_MFCC = 13
    private val MEL_CENTERS_HZ: FloatArray = run {
        fun hzToMel(f: Double) = 2595.0 * kotlin.math.log10(1.0 + f / 700.0)
        fun melToHz(m: Double) = 700.0 * (Math.pow(10.0, m / 2595.0) - 1.0)
        val lo = hzToMel(120.0)
        val hi = hzToMel(3800.0)
        FloatArray(NUM_MEL_BINS) { i ->
            melToHz(lo + (hi - lo) * i / (NUM_MEL_BINS - 1).toDouble()).toFloat()
        }
    }
    private val COARSE_BAND_STARTS = intArrayOf(0, 2, 5, 8, 11, 13)

    fun extractNormalized(pcm16Le: ByteArray, length: Int, sampleRateHz: Int = JarvisLiveProtocol.INPUT_SAMPLE_RATE_HZ): FloatArray? {
        val sampleCount = minOf(length, pcm16Le.size) / 2
        if (sampleCount < 256) return null
        val samples = FloatArray(sampleCount)
        var sumSq = 0.0
        for (i in 0 until sampleCount) {
            val lo = pcm16Le[i * 2].toInt() and 0xFF
            val hi = pcm16Le[i * 2 + 1].toInt()
            val s = ((hi shl 8) or lo).toShort() / 32768f
            samples[i] = s
            sumSq += s * s
        }
        val rms = sqrt(sumSq / sampleCount).toFloat()
        if (rms < 0.015f) return null

        // Gain-normalize + Hann window (800 samples = 50ms @ 16kHz) so soft vs loud speech stays consistent
        val winLen = minOf(sampleCount, 800)
        val windowed = FloatArray(winLen)
        val invRms = 1f / rms
        val denom = (winLen - 1).coerceAtLeast(1).toDouble()
        for (i in 0 until winLen) {
            val hann = (0.5 - 0.5 * cos(2.0 * PI * i / denom)).toFloat()
            windowed[i] = samples[i] * invRms * hann
        }

        val melPowers = DoubleArray(NUM_MEL_BINS)
        val logMels = DoubleArray(NUM_MEL_BINS)
        var totalMelPower = 1e-9
        var weightedFreqSum = 0.0
        var highBandPower = 0.0
        var logGeoSum = 0.0
        for (i in 0 until NUM_MEL_BINS) {
            val p = goertzelPower(windowed, MEL_CENTERS_HZ[i], sampleRateHz)
            melPowers[i] = p
            logMels[i] = ln(1e-4 + p * 25.0)
            totalMelPower += p
            weightedFreqSum += p * MEL_CENTERS_HZ[i]
            if (i >= 8) highBandPower += p
            logGeoSum += ln(p + 1e-8)
        }

        val out = FloatArray(FEATURE_DIM)
        // 13 MFCCs (c1..c13, omitting c0 for volume invariance)
        val dctScale = sqrt(2.0 / NUM_MEL_BINS.toDouble())
        for (k in 1..NUM_MFCC) {
            var sum = 0.0
            for (n in 0 until NUM_MEL_BINS) {
                sum += logMels[n] * cos(PI * k * (n + 0.5) / NUM_MEL_BINS.toDouble())
            }
            out[k - 1] = (sum * dctScale).toFloat()
        }

        // 6 coarse Mel energy bands
        for (bi in COARSE_BAND_STARTS.indices) {
            val start = COARSE_BAND_STARTS[bi]
            var avg = 0.0
            var cnt = 0
            for (j in start until minOf(start + 3, NUM_MEL_BINS)) {
                avg += melPowers[j]
                cnt++
            }
            if (cnt > 0) avg /= cnt.toDouble()
            out[NUM_MFCC + bi] = ln(1.0 + avg * 12.0).toFloat()
        }

        // Pitch F0 + spectral centroid + high-band ratio + ZCR + spectral flatness
        val pitchHz = estimatePitchHz(samples, sampleRateHz)
        val centroidNorm = (weightedFreqSum / totalMelPower / 3800.0).toFloat().coerceIn(0f, 1f)
        val highRatio = (highBandPower / totalMelPower).toFloat().coerceIn(0f, 1f)
        val zcr = computeZeroCrossingRate(pcm16Le, length)
        val geomMean = kotlin.math.exp(logGeoSum / NUM_MEL_BINS.toDouble())
        val flatness = (geomMean / (totalMelPower / NUM_MEL_BINS.toDouble())).toFloat().coerceIn(0f, 1f)

        out[19] = ((pitchHz - 70f) / 290f).coerceIn(0f, 1f) * 1.4f
        out[20] = centroidNorm * 1.2f
        out[21] = highRatio * 1.2f
        out[22] = (zcr * 2.2f).coerceIn(0f, 1f)
        out[23] = flatness * 0.6f
        return l2Normalize(out)
    }

    fun computeConsistency(samples: List<FloatArray>, centroid: List<Float>): Float {
        val valid = samples.filter { it.size == FEATURE_DIM }
        if (valid.isEmpty()) return 0f
        return valid.map { cosineSimilarity(it.toList(), centroid).coerceIn(0f, 1f) }
            .average()
            .toFloat()
            .coerceIn(0f, 1f)
    }

    fun averageVectors(samples: List<FloatArray>): List<Float>? {
        val valid = samples.filter { it.size == FEATURE_DIM }
        if (valid.isEmpty()) return null
        val acc = FloatArray(FEATURE_DIM)
        valid.forEach { vec ->
            for (i in 0 until FEATURE_DIM) acc[i] += vec[i]
        }
        val inv = 1f / valid.size.toFloat()
        for (i in 0 until FEATURE_DIM) acc[i] *= inv
        return l2Normalize(acc).toList()
    }

    fun cosineSimilarity(a: List<Float>, b: List<Float>): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na * nb)
        return if (denom < 1e-6) 0f else (dot / denom).toFloat().coerceIn(-1f, 1f)
    }

    fun matchesOwner(candidate: List<Float>, profile: JarvisOwnerVoiceprint, threshold: Float): Boolean =
        cosineSimilarity(candidate, profile.features) >= threshold.coerceIn(0.55f, 0.95f)

    fun computeZeroCrossingRate(pcm16Le: ByteArray, length: Int): Float {
        val count = minOf(length, pcm16Le.size) / 2
        if (count < 2) return 0f
        var crossings = 0
        var prev = ((pcm16Le[1].toInt() shl 8) or (pcm16Le[0].toInt() and 0xFF)).toShort()
        for (i in 1 until count) {
            val cur = ((pcm16Le[i * 2 + 1].toInt() shl 8) or (pcm16Le[i * 2].toInt() and 0xFF)).toShort()
            if ((prev >= 0 && cur < 0) || (prev < 0 && cur >= 0)) crossings++
            prev = cur
        }
        return crossings.toFloat() / (count - 1).toFloat()
    }

    private fun goertzelPower(samples: FloatArray, targetHz: Float, sampleRateHz: Int): Double {
        val n = samples.size
        if (n == 0) return 0.0
        val omega = (2.0 * PI * targetHz) / sampleRateHz.toDouble()
        val coeff = 2.0 * cos(omega)
        var sPrev = 0.0
        var sPrev2 = 0.0
        for (i in 0 until n) {
            val s = samples[i] + coeff * sPrev - sPrev2
            sPrev2 = sPrev
            sPrev = s
        }
        val power = sPrev2 * sPrev2 + sPrev * sPrev - coeff * sPrev * sPrev2
        return (power / (n.toDouble() * n.toDouble())).coerceAtLeast(0.0)
    }

    private fun estimatePitchHz(samples: FloatArray, sampleRateHz: Int): Float {
        val win = minOf(samples.size, 800)
        val minLag = (sampleRateHz / 360).coerceAtLeast(10)
        val maxLag = (sampleRateHz / 70).coerceAtMost(win / 2)
        if (maxLag <= minLag) return 150f
        var bestLag = minLag
        var bestCorr = -1.0
        var lag = minLag
        while (lag <= maxLag) {
            var corr = 0.0
            var i = 0
            while (i < win - lag) {
                corr += samples[i] * samples[i + lag]
                i += 2
            }
            if (corr > bestCorr) {
                bestCorr = corr
                bestLag = lag
            }
            lag++
        }
        return (sampleRateHz.toFloat() / bestLag.toFloat()).coerceIn(70f, 360f)
    }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var normSq = 0.0
        for (v in vec) normSq += v * v
        val norm = sqrt(normSq).toFloat()
        if (norm < 1e-6f) return vec
        return FloatArray(vec.size) { i -> vec[i] / norm }
    }
}
