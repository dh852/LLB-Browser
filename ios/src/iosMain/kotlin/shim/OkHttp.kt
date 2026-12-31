@file:OptIn(kotlinx.cinterop.BetaInteropApi::class)

package okhttp3

import java.net.percent
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import okio.Buffer
import okio.BufferedSource
import okio.IOException
import okio.Source
import okio.Timeout
import okio.buffer
import platform.Foundation.NSCondition
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.setHTTPShouldHandleCookies
import platform.Foundation.NSURL
import platform.Foundation.NSURLComponents
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSURLResponse
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDataDelegateProtocol
import platform.Foundation.NSURLSessionDataTask
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSURLSessionResponseAllow
import platform.Foundation.NSURLSessionResponseDisposition
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.darwin.NSObject
import shim.toByteArray
import shim.toNSData
import java.util.concurrent.TimeUnit

/** The part of OkHttp that the shared code uses, over the network of the system. */
class HttpUrl internal constructor(private val text: String) {
    private val parts = NSURLComponents.componentsWithString(text)!!
    val host: String get() = parts.host.orEmpty()
    val isHttps get() = parts.scheme == "https"
    val scheme get() = parts.scheme.orEmpty()
    val port: Int get() = parts.port?.intValue ?: if (isHttps) 443 else 80
    fun newBuilder() = Builder(text)
    override fun toString() = text

    class Builder internal constructor(private var base: String?) {
        constructor() : this(null)
        private var scheme = "http"
        private var host = ""
        private var port = 80
        private val path = StringBuilder()
        private val query = mutableListOf<String>()
        fun scheme(value: String) = apply { scheme = value }
        fun host(value: String) = apply { host = value }
        fun port(value: Int) = apply { port = value }
        fun addPathSegment(value: String) = apply { path.append('/').append(percent(value, "-._~")) }
        fun addPathSegments(value: String) = apply { value.split('/').forEach(::addPathSegment) }
        fun addQueryParameter(name: String, value: String?) = apply { query += percent(name, "-._~") + "=" + percent(value.orEmpty(), "-._~") }
        fun build(): HttpUrl {
            val start = base ?: "$scheme://$host:$port$path"
            return HttpUrl(if (query.isEmpty()) start else start + (if ('?' in start) "&" else "?") + query.joinToString("&"))
        }
    }

    companion object {
        fun String.toHttpUrlOrNull(): HttpUrl? {
            val parts = NSURLComponents.componentsWithString(this) ?: return null
            if (parts.scheme?.lowercase() !in setOf("http", "https") || parts.host.isNullOrEmpty()) return null
            return HttpUrl(this)
        }
        fun String.toHttpUrl() = toHttpUrlOrNull() ?: throw IllegalArgumentException(this)
    }
}

class MediaType(val text: String) {
    companion object {
        fun String.toMediaType() = MediaType(this)
        fun String.toMediaTypeOrNull(): MediaType? = MediaType(this)
    }
}

class RequestBody(val data: ByteArray, val type: MediaType?) {
    companion object {
        fun String.toRequestBody(type: MediaType? = null) = RequestBody(encodeToByteArray(), type)
        fun ByteArray.toRequestBody(type: MediaType? = null) = RequestBody(this, type)
    }
}

class Request internal constructor(val url: HttpUrl, internal val headers: Map<String, String>, internal val body: RequestBody?, internal val tag: Any?) {
    /** Only one kind of tag is in use. */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> tag(): T? = tag as T?
    fun header(name: String) = headers[name]

    class Builder {
        private var url: HttpUrl? = null
        private val headers = LinkedHashMap<String, String>()
        private var body: RequestBody? = null
        private var tag: Any? = null
        fun url(value: String) = apply { url = with(HttpUrl) { value.toHttpUrl() } }
        fun url(value: HttpUrl) = apply { url = value }
        fun header(name: String, value: String) = apply { headers[name] = value }
        fun post(value: RequestBody) = apply { body = value }
        fun tag(value: Any?) = apply { tag = value }
        fun build() = Request(url!!, headers.toMap(), body, tag)
    }
}

class ResponseBody internal constructor(private val source: BufferedSource, private val length: Long, private val type: String?) {
    fun source() = source
    fun string() = source.readUtf8()
    fun bytes() = source.readByteArray()
    fun contentLength() = length
    fun contentType() = type?.let(::MediaType)
    fun byteStream(): java.io.InputStream = java.io.SourceStream(source)
}

class Response internal constructor(val request: Request, val code: Int, private val headers: Map<String, String>, val body: ResponseBody, private val call: Call) : AutoCloseable {
    val isSuccessful get() = code in 200..299
    fun header(name: String): String? = headers[name.lowercase()]
    fun header(name: String, other: String?): String? = header(name) ?: other
    override fun close() = call.end()
}

interface Callback {
    fun onFailure(call: Call, e: IOException)
    fun onResponse(call: Call, response: Response)
}

class OkHttpClient private constructor(private val connect: Long, private val read: Long, private val whole: Long) {
    constructor() : this(10_000, 10_000, 0)

    fun newBuilder() = Builder(connect, read, whole)
    fun newCall(request: Request) = Call(request, connect, read, whole)

    class Builder internal constructor(private var connect: Long, private var read: Long, private var whole: Long) {
        constructor() : this(10_000, 10_000, 0)
        fun connectTimeout(value: Long, unit: TimeUnit) = apply { connect = unit.toMillis(value) }
        fun readTimeout(value: Long, unit: TimeUnit) = apply { read = unit.toMillis(value) }
        fun callTimeout(value: Long, unit: TimeUnit) = apply { whole = unit.toMillis(value) }
        fun build() = OkHttpClient(connect, read, whole)
    }
}

class Call internal constructor(private val request: Request, private val connectMs: Long, private val readMs: Long, private val wholeMs: Long) {
    private val incoming = Incoming()
    private var session: NSURLSession? = null
    private var task: NSURLSessionDataTask? = null
    private var isCancelled = false

    /** Blocks until the headers have come. */
    fun execute(): Response {
        val url = request.url
        // The system waits long for a silent computer at home, so whether it is there is found out first.
        if (HOME.matches(url.host) && !app.learnbrowser.isPortOpen(url.host, url.port, connectMs.toInt())) throw IOException("no connection")
        val native = NSMutableURLRequest(NSURL(string = url.toString()))
        native.setTimeoutInterval((connectMs + readMs) / 1000.0)
        native.setCachePolicy(NSURLRequestReloadIgnoringLocalCacheData)
        native.setHTTPShouldHandleCookies(false)
        for ((name, value) in request.headers) native.setValue(value, forHTTPHeaderField = name)
        request.body?.let {
            native.setHTTPMethod("POST")
            native.setHTTPBody(it.data.toNSData())
            it.type?.let { type -> native.setValue(type.text, forHTTPHeaderField = "Content-Type") }
        }
        val config = NSURLSessionConfiguration.ephemeralSessionConfiguration
        config.timeoutIntervalForRequest = (connectMs + readMs) / 1000.0
        if (wholeMs > 0) config.timeoutIntervalForResource = wholeMs / 1000.0
        val session = NSURLSession.sessionWithConfiguration(config, incoming, null)
        val task = session.dataTaskWithRequest(native)
        this.session = session
        this.task = task
        if (isCancelled) throw IOException("cancelled").also { end() }
        task.resume()
        val answer = try {
            incoming.waitForHead()
        } catch (e: IOException) {
            end()
            throw e
        }
        val headers = answer.allHeaderFields.entries.associate { it.key.toString().lowercase() to it.value.toString() }
        val length = headers["content-length"]?.toLongOrNull() ?: -1
        return Response(request, answer.statusCode.toInt(), headers, ResponseBody(incoming.source().buffer(), length, headers["content-type"]), this)
    }

    fun enqueue(callback: Callback) {
        CoroutineScope(Dispatchers.IO).launch {
            val response = try {
                execute()
            } catch (e: IOException) {
                return@launch callback.onFailure(this@Call, e)
            }
            callback.onResponse(this@Call, response)
        }
    }

    fun cancel() {
        isCancelled = true
        end()
    }

    internal fun end() {
        task?.cancel()
        session?.invalidateAndCancel()
        incoming.stop()
    }

    private companion object {
        /** Addresses of home networks. */
        val HOME = Regex("(10|127|192\\.168|172\\.(1[6-9]|2\\d|3[01])|169\\.254)(\\.\\d+)+")
    }
}

/** What comes from the network waits here until it is read. */
private class Incoming : NSObject(), NSURLSessionDataDelegateProtocol {
    private val lock = NSCondition()
    private val data = Buffer()
    private var head: NSHTTPURLResponse? = null
    private var isEnded = false
    private var problem: String? = null

    private inline fun <T> locked(action: () -> T): T {
        lock.lock()
        try {
            return action()
        } finally {
            lock.unlock()
        }
    }

    fun waitForHead(): NSHTTPURLResponse = locked {
        while (head == null && !isEnded) lock.wait()
        head ?: throw IOException(problem ?: "no answer")
    }

    fun stop() = locked {
        if (!isEnded) {
            isEnded = true
            problem = "cancelled"
        }
        lock.broadcast()
    }

    fun read(sink: Buffer, byteCount: Long): Long = locked {
        while (data.size == 0L && !isEnded) lock.wait()
        if (data.size > 0) data.read(sink, byteCount) else problem?.let { throw IOException(it) } ?: -1L
    }

    fun source(): Source = object : Source {
        override fun read(sink: Buffer, byteCount: Long) = this@Incoming.read(sink, byteCount)
        override fun timeout() = Timeout.NONE
        override fun close() = Unit
    }

    @ObjCSignatureOverride
    override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveResponse: NSURLResponse, completionHandler: (NSURLSessionResponseDisposition) -> Unit) {
        locked {
            head = didReceiveResponse as? NSHTTPURLResponse
            lock.broadcast()
        }
        completionHandler(NSURLSessionResponseAllow)
    }

    @ObjCSignatureOverride
    override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveData: NSData) = locked {
        data.write(didReceiveData.toByteArray())
        lock.broadcast()
    }

    @ObjCSignatureOverride
    override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
        locked {
            if (!isEnded) problem = didCompleteWithError?.localizedDescription
            isEnded = true
            lock.broadcast()
        }
        session.finishTasksAndInvalidate()
    }
}
