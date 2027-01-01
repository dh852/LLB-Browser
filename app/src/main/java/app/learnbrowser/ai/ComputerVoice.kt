package app.learnbrowser.ai

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Sound with 16 bits. */
class Pcm(val samples: ShortArray, val rate: Int)

/**
 * Text read by the computer with the same voices as on the phone, but several times quicker.
 * The computer has two voices, each with its own address: [ENGLISH] and [WORLD].
 * The other side is pc/gate/speech.go.
 */
class ComputerVoice(
    private val computer: () -> Computer?,
    private val away: () -> Away?,
    private val phoneId: () -> String,
    private val network: () -> List<String> = ComputerFinder()::network,
    private val port: Int = ComputerAiService.PAIR_PORT,
    private val path: String = ENGLISH,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    enum class Problem {
        /** Switched off or out of reach. */
        OFF,

        /** It answers, but the voice is not installed there. */
        NO_VOICE,
    }

    private val home = OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).callTimeout(40, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS).build()
    private val distant = home.newBuilder().connectTimeout(8, TimeUnit.SECONDS).build()

    /** Why the last text was not read, or null when all is well. */
    @Volatile
    var problem: Problem? = null
        private set
    @Volatile
    private var quietUntil = Long.MIN_VALUE

    /** The way that worked last and the network it worked in. */
    @Volatile
    private var lastWay: Pair<List<String>, Boolean>? = null

    val isKnown get() = computer() != null

    /** False while there is no use in asking. */
    val isWorthAsking get() = isKnown && now() >= quietUntil

    /**
     * Null when the computer cannot read it now; [problem] tells more. A text in another language is no problem.
     * A computer that keeps silent for [patience] counts as switched off.
     */
    suspend fun speak(text: String, speaker: Int, patience: Long = PATIENCE_MS, language: String? = null): Pcm? {
        if (!isWorthAsking) return null
        var isAnswered = false
        return withTimeoutOrNull(patience) { request(text, speaker, language).also { isAnswered = true } }
            ?: if (isAnswered) null else failed(Problem.OFF)
    }

    private suspend fun request(text: String, speaker: Int, language: String?): Pcm? {
        return ask { isAway ->
            val body = JSONObject().put("text", text).put("speaker", speaker).put("compact", isAway).putOpt("language", language)
            post(body.toString().toRequestBody(JSON))
        }?.use { response ->
            if (response.code == OTHER_LANGUAGE) return null
            val rate = response.header("X-Rate")?.toIntOrNull() ?: return null
            val bytes = try {
                response.body.bytes()
            } catch (_: IOException) {
                return failed(Problem.OFF)
            }
            Pcm(if (response.request.tag(Boolean::class.javaObjectType) == true) decompress(bytes) else samples(bytes), rate)
                .takeIf { it.samples.isNotEmpty() }
        }
    }

    /** Whether the voice is there and works. */
    suspend fun check(): Boolean {
        if (!isKnown) return false
        quietUntil = Long.MIN_VALUE
        return ask { this }?.use { true } ?: false
    }

    /** Tries the way that is likely to work first, then the other one. */
    private suspend fun ask(build: Request.Builder.(isAway: Boolean) -> Request.Builder): Response? {
        val known = computer() ?: return null
        val net = network()
        val away = away()
        val awayFirst = lastWay?.takeIf { it.first == net }?.second ?: net.isEmpty()
        var problem = Problem.OFF
        for (isAway in listOf(awayFirst, !awayFirst)) {
            if (isAway && away == null) continue
            val url = (if (isAway) "${away!!.address}/$path".toHttpUrlOrNull() else homeUrl(known.address)) ?: continue
            val request = Request.Builder().url(url).tag(Boolean::class.javaObjectType, isAway).build(isAway)
            if (isAway) request.header("Authorization", "Bearer ${away!!.key}") else request.header("X-LLB-Phone", phoneId())
            val response = try {
                (if (isAway) distant else home).newCall(request.build()).await()
            } catch (_: IOException) {
                continue
            }
            if (response.isSuccessful || response.code == OTHER_LANGUAGE) {
                lastWay = net to isAway
                this.problem = null
                return response
            }
            response.close()
            // An older program on the computer does not know this address.
            if (response.code in setOf(403, 404, 503)) problem = Problem.NO_VOICE
        }
        return failed(problem)
    }

    private fun failed(problem: Problem): Nothing? {
        this.problem = problem
        lastWay = null
        quietUntil = now() + if (problem == Problem.OFF) OFF_PAUSE_MS else NO_VOICE_PAUSE_MS
        return null
    }

    private fun homeUrl(address: String): HttpUrl? {
        val host = "http://$address/".toHttpUrlOrNull()?.host ?: return null
        return HttpUrl.Builder().scheme("http").host(host).port(port).addPathSegments(path).build()
    }

    /** Cancelling also stops the work on the computer. */

    companion object {
        const val ENGLISH = "speech"

        /** Supertonic: Russian and thirty more languages. */
        const val WORLD = "speech/world"
        private const val OTHER_LANGUAGE = 422
        private const val PATIENCE_MS = 20_000L
        private const val OFF_PAUSE_MS = 20_000L
        private const val NO_VOICE_PAUSE_MS = 120_000L
        private val JSON = "application/json".toMediaType()

        private fun samples(bytes: ByteArray): ShortArray {
            val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            return ShortArray(data.remaining()).also(data::get)
        }

        private val STEPS = intArrayOf(
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157,
            173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707,
            1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635,
            13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
        )
        private val TURNS = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)

        /** IMA ADPCM, four bits for every sample. It saves mobile traffic. */
        fun decompress(bytes: ByteArray): ShortArray {
            if (bytes.size < 4) return ShortArray(0)
            val count = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt().coerceIn(0, (bytes.size - 4) * 2)
            var last = 0
            var index = 0
            return ShortArray(count) { i ->
                val code = (bytes[4 + i / 2].toInt() shr (4 * (i % 2))) and 15
                val step = STEPS[index]
                var change = step shr 3
                if (code and 4 != 0) change += step
                if (code and 2 != 0) change += step shr 1
                if (code and 1 != 0) change += step shr 2
                last = (if (code and 8 != 0) last - change else last + change).coerceIn(-32768, 32767)
                index = (index + TURNS[code and 7]).coerceIn(0, STEPS.lastIndex)
                last.toShort()
            }
        }
    }
}

/** Waits without holding a thread, and stops the call when nobody waits any more. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
        override fun onResponse(call: Call, response: Response) = continuation.resume(response) { _, late, _ -> late.close() }
    })
}
