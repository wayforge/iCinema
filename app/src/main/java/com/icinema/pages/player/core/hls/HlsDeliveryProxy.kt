package com.icinema.pages.player.core.hls

import com.icinema.data.network.NetworkStatus

import android.util.Log
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * L2: serve clean playlists/TS for local playback and cast.
 * The manifest decides which segments are visible; all advertised resources remain readable.
 */
@Singleton
class HlsDeliveryProxy @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val manifestRewriter: HlsManifestRewriter,
    private val cache: HlsPersistentCache,
    private val adRuleStore: HlsAdRuleStore,
    private val ingestEngine: HlsIngestEngine,
    private val network: NetworkStatus
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val accessTokenLock = Any()
    private val lanAccessTokens = mutableMapOf<String, Long>()
    private val playbackManifests = LinkedHashMap<String, PlaybackManifests>(16, 0.75f, true)
    private var serverSocket: ServerSocket? = null
    private var port: Int = 0

    fun proxyUrl(
        originUrl: String,
        type: HlsProxyResourceType,
        target: HlsProxyTarget,
        parentPlaylistUrl: String? = null,
        accessToken: String? = null,
        playbackSession: String? = null
    ): String {
        ensureStarted()
        val host = when (target) {
            HlsProxyTarget.Loopback -> LOOPBACK_HOST
            HlsProxyTarget.Lan -> localIpv4Address() ?: LOOPBACK_HOST
        }
        val path = when (type) {
            HlsProxyResourceType.Manifest -> MANIFEST_PATH
            HlsProxyResourceType.Resource -> RESOURCE_PATH
        }
        val query = buildString {
            append("u=").append(URLEncoder.encode(originUrl, Charsets.UTF_8.name()))
            if (!parentPlaylistUrl.isNullOrBlank()) {
                append("&p=").append(URLEncoder.encode(parentPlaylistUrl, Charsets.UTF_8.name()))
            }
            if (playbackSession != null) append("&session=").append(playbackSession)
            if (target == HlsProxyTarget.Lan) {
                append("&").append(ACCESS_TOKEN_QUERY).append("=")
                    .append(accessToken ?: issueLanAccessToken())
            }
        }
        return "http://$host:$port$path?$query"
    }

    internal fun playbackUrl(originUrl: String, target: HlsProxyTarget, timeline: HlsPlaybackTimeline?,
                             refreshChildren: Boolean, offline: Boolean, downloadOnly: Boolean = false): String {
        val session = UUID.randomUUID().toString()
        synchronized(playbackManifests) {
            playbackManifests[session] = PlaybackManifests(timeline, refreshChildren, offline, downloadOnly,
                ingestEngine.currentGeneration())
            if (playbackManifests.size > 32) playbackManifests.remove(playbackManifests.keys.first())
        }
        return proxyUrl(originUrl, HlsProxyResourceType.Manifest, target, playbackSession = session)
    }

    fun resourceUrl(originUrl: String, target: HlsProxyTarget): String {
        return proxyUrl(
            originUrl = originUrl,
            type = HlsProxyResourceType.Resource,
            target = target
        )
    }

    /** Cache and classify a standalone TS before the ad-rule preview plays it. */
    fun prepareSegmentPreview(
        playlistUrl: String,
        segmentUrl: String,
        target: HlsProxyTarget = HlsProxyTarget.Loopback
    ): String {
        if (!network.online.value && !cache.isCached(segmentUrl)) {
            error("此片段没有保存在本机，联网后可查看")
        }
        val fingerprint = ensureSegmentFingerprint(segmentUrl)
        val matched = adRuleStore.matchingAdRules(
            playlistUrl = playlistUrl,
            segmentUrl = segmentUrl,
            contentFingerprint = fingerprint,
            recordHits = true
        )
        Log.i(
            TAG,
            "preview classify rules=${matched.size} fp=${fingerprint?.sha256?.take(8)} " +
                "url=${segmentUrl.takeLast(96)}"
        )
        return resourceUrl(segmentUrl, target)
    }

    fun markCurrentSegmentAsAd(
        originUrl: String,
        playbackPositionMs: Long,
        videoTitle: String,
        episodeTitle: String,
        timeline: HlsPlaybackTimeline? = null
    ): Result<MarkedHlsAdSegment> {
        return runCatching {
            val target = (if (timeline != null) {
                ingestEngine.resolveSegment(originUrl, playbackPositionMs, timeline)
            } else ingestEngine.resolveSegment(originUrl, playbackPositionMs))
                ?: throw IllegalStateException("还没有捕获到当前播放片段，请播放几秒后再标记")
            val segment = target.segment
            val fingerprint = ensureSegmentFingerprint(segment.url)
            val rule = adRuleStore.upsertMarkedSegment(
                playlistUrl = target.playlistUrl,
                segmentUrl = segment.url,
                durationSeconds = segment.durationSeconds,
                contentFingerprint = fingerprint,
                videoTitle = videoTitle,
                episodeTitle = episodeTitle
            )
            val shortHash = rule.contentSha256?.take(8)
            val message = when {
                shortHash != null ->
                    "已标记广告（内容指纹 $shortHash，相同 TS 跨清单有效）"
                fingerprint == null ->
                    "已标记广告（仅 URL，下载后补指纹可跨清单）"
                else ->
                    "已标记广告（内容指纹，相同 TS 跨清单有效）"
            }
            MarkedHlsAdSegment(
                rule = rule,
                message = message,
                segmentEndPositionMs = segment.durationSeconds?.let { duration ->
                    segment.startSeconds?.let { ((it + duration) * 1000).roundToLong() }
                }
            )
        }
    }

    private fun ensureSegmentFingerprint(segmentUrl: String): HlsContentFingerprint? = cache.withResourceLock(segmentUrl) {
        cache.contentFingerprint(segmentUrl)?.let { return@withResourceLock it }
        if (!network.online.value) return@withResourceLock null
        runCatching {
            val request = Request.Builder().url(segmentUrl).get().build()
            okHttpClient.newCall(request).execute().use { response ->
                if (response.code != 200) return@use null
                val body = response.body ?: return@use null
                cache.writeFromStream(
                    url = segmentUrl,
                    contentType = body.contentType()?.toString(),
                    input = body.byteStream(),
                    expectedLength = body.contentLength().takeIf { it >= 0 }
                )
            }
            cache.contentFingerprint(segmentUrl)
        }.getOrNull()
    }

    private fun ensureStarted() {
        if (serverSocket != null) return
        synchronized(lock) {
            if (serverSocket != null) return
            val socket = ServerSocket(0, BACKLOG, InetAddress.getByName(BIND_HOST))
            serverSocket = socket
            port = socket.localPort
            scope.launch {
                acceptLoop(socket)
            }
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            runCatching {
                val client = socket.accept()
                scope.launch {
                    runCatching { handleClient(client) }
                        .onFailure { error ->
                            if (!error.isClientDisconnect()) {
                                Log.d(TAG, "client handler failed error=${error.message}", error)
                            }
                        }
                }
            }.onFailure { error ->
                if (!socket.isClosed) {
                    Log.d(TAG, "accept failed error=${error.message}")
                }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            client.soTimeout = SOCKET_TIMEOUT_MS
            val request = parseRequest(
                input = client.getInputStream(),
                isLoopbackClient = client.inetAddress.isLoopbackAddress
            ) ?: return
            val output = ResponseOutput(client.getOutputStream())
            runCatching {
                if (request.target == HlsProxyTarget.Lan && !isValidLanAccessToken(request.query[ACCESS_TOKEN_QUERY])) {
                    writeTextResponse(
                        output = output,
                        statusCode = 403,
                        contentType = "text/plain",
                        body = "Forbidden",
                        headersOnly = request.method == "HEAD"
                    )
                    return@runCatching
                }
                when (request.path) {
                    MANIFEST_PATH -> serveManifest(output, request)
                    RESOURCE_PATH -> serveResource(output, request)
                    else -> writeTextResponse(output, 404, "text/plain", "Not found", request.method == "HEAD")
                }
            }.onFailure { error ->
                if (!error.isClientDisconnect()) {
                    Log.d(TAG, "request failed path=${request.path} error=${error.message}", error)
                    if (output.started) return@onFailure
                    runCatching {
                        writeTextResponse(
                            output = output,
                            statusCode = 502,
                            contentType = "text/plain",
                            body = error.message ?: "Proxy error",
                            headersOnly = request.method == "HEAD"
                        )
                    }.onFailure { writeError ->
                        if (!writeError.isClientDisconnect()) {
                            Log.d(TAG, "failed to write error response path=${request.path} writeError=${writeError.message}", writeError)
                        }
                    }
                }
            }
        }
    }

    private fun serveManifest(output: OutputStream, request: ProxyRequest) {
        val originUrl = request.query["u"] ?: throw IllegalArgumentException("missing url")
        val session = request.query["session"]
        val playback = synchronized(playbackManifests) { playbackManifests[session] }
        val generation = playback?.generation ?: ingestEngine.currentGeneration()
        val cacheGeneration = cache.generation
        val upstreamResult = runCatching {
            playback?.timeline?.manifests?.get(originUrl)?.let {
                return@runCatching UpstreamManifestResult.Succeeded(it, fromCache = true)
            }
            cache.withResourceLock(originUrl) {
                playback?.renewedManifests?.get(originUrl)?.let {
                    return@withResourceLock UpstreamManifestResult.Succeeded(it)
                }
                val refresh = network.online.value && playback?.refreshChildren == true
                cache.cachedPlaybackManifest(originUrl, offline = playback?.offline == true || !network.online.value)
                    ?.takeIf { !refresh && isReusableHlsPlaylist(it) }?.let {
                    return@withResourceLock UpstreamManifestResult.Succeeded(it, fromCache = true)
                }
                if (playback?.downloadOnly == true || !network.online.value) {
                    return@withResourceLock UpstreamManifestResult.Failed(503, offline = true)
                }
                val upstreamRequest = Request.Builder().url(originUrl).apply {
                    if (refresh) header("Cache-Control", "no-cache")
                }.build()
                okHttpClient.newCall(upstreamRequest).execute().use { response ->
                    if (response.code != 200) {
                        return@use UpstreamManifestResult.Failed(response.code)
                    }
                    val body = response.body?.string()?.takeIf(::isHlsPlaylist)
                        ?: return@use UpstreamManifestResult.Failed(502)
                    runCatching {
                        cache.writePlaybackManifest(originUrl, HLS_CONTENT_TYPE, body, refresh, cacheGeneration)
                    }
                    if (refresh && isReusableHlsPlaylist(body)) playback?.renewedManifests?.put(originUrl, body)
                    UpstreamManifestResult.Succeeded(body)
                }
            }
        }
        val upstreamManifest = upstreamResult.getOrNull() as? UpstreamManifestResult.Succeeded
        val playlist = upstreamManifest?.playlist?.takeIf { it.isNotBlank() }
        if (playlist == null) {
            val failure = upstreamResult.getOrNull() as? UpstreamManifestResult.Failed
            writeTextResponse(
                output,
                failure?.statusCode ?: 502,
                "text/plain",
                "Manifest temporarily unavailable",
                request.method == "HEAD",
                failure = when {
                    failure?.offline == true -> HlsProxyFailure.OFFLINE_MISS
                    failure?.statusCode in HlsProxyFailure.expiredStatusCodes -> HlsProxyFailure.EXPIRED
                    else -> null
                }
            )
            return
        }

        // Fast path: snapshot + rewrite + respond. Never hash/classify on this thread —
        // that starved Dispatchers.IO and delayed ExoPlayer's next m3u8/TS requests.
        val offline = playback?.offline == true || playback?.downloadOnly == true || !network.online.value
        val pinVariant = offline || playback?.timeline?.inspectionEnabled == true
        val savedVariant = if (pinVariant) {
            val selected = playback?.timeline?.selectedChildren?.get(originUrl)
            manifestRewriter.variants(originUrl, playlist).firstOrNull { it.url == selected }
                ?: ingestEngine.cachedVariant(originUrl, playlist)
        } else null
        val savedAudio = savedVariant?.let { manifestRewriter.audioRendition(originUrl, playlist, it.audioGroup) }
        val isMaster = pinVariant && manifestRewriter.variants(originUrl, playlist).isNotEmpty()
        ingestEngine.recordManifestSnapshot(originUrl, playlist, preferredChild = savedVariant?.url,
            expectedGeneration = generation)
        val target = request.target
        val adUrls = if (session == null) ingestEngine.adUrlsForRewrite(originUrl) else {
            playback?.timeline?.takeIf { it.playlistUrl == originUrl }?.cutUrls.orEmpty()
        }
        val rewritten = manifestRewriter.rewrite(
            playlistUrl = originUrl,
            playlist = playlist,
            knownAdResourceUrls = adUrls,
            includeManifest = { url ->
                if (isMaster) url == savedVariant?.url || url == savedAudio
                else !offline || cache.isCached(url)
            }
        ) { url, type ->
            proxyUrl(
                originUrl = url,
                type = type,
                target = target,
                parentPlaylistUrl = originUrl.takeIf { type == HlsProxyResourceType.Resource },
                accessToken = request.query[ACCESS_TOKEN_QUERY],
                playbackSession = session
            )
        }
        Log.i(
            TAG,
            "serveManifest cache=${upstreamManifest?.fromCache} origin=${originUrl.take(96)} ads=${adUrls.size} " +
                "outBytes=${rewritten.playlist.length} prefetch=${rewritten.prefetchUrls.size}"
        )
        writeTextResponse(
            output = output,
            statusCode = 200,
            contentType = HLS_CONTENT_TYPE,
            body = rewritten.playlist,
            headersOnly = request.method == "HEAD",
            cacheControl = "no-store"
        )
        // Fill missing segments in background after response is out.
        scope.launch {
            if (network.online.value && playback?.downloadOnly != true) {
                ingestEngine.continueSession(originUrl, playlist, expectedGeneration = generation)
            }
        }
    }

    private fun serveResource(output: OutputStream, request: ProxyRequest) {
        val originUrl = request.query["u"] ?: throw IllegalArgumentException("missing url")
        val playback = synchronized(playbackManifests) { playbackManifests[request.query["session"]] }
        val cacheGeneration = cache.generation
        val parentPlaylist = request.query["p"]
        val range = request.headers["range"]?.let(::parseRangeHeader)
        val inspectedSegment = playback?.timeline?.takeIf { request.target == HlsProxyTarget.Loopback && it.inspectionEnabled }
            ?.segments?.indexOfFirst { it.url == originUrl } ?: -1
        if (inspectedSegment >= 0 && !cache.isCached(originUrl)) {
            // Media3 can prefetch past its presentation boundary. It must not bypass the
            // inspector and request later content upstream before preceding ad resources.
            val waitStarted = android.os.SystemClock.elapsedRealtime()
            val deadline = waitStarted + 45_000L
            Log.i(TAG, "waitInspection segment=$inspectedSegment generation=${playback?.generation}")
            while (!cache.isCached(originUrl) && network.online.value && playback?.downloadOnly != true &&
                playback?.generation == ingestEngine.currentGeneration() &&
                android.os.SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(50L)
            }
            Log.i(TAG, "waitInspection ended segment=$inspectedSegment " +
                "waitMs=${android.os.SystemClock.elapsedRealtime() - waitStarted} cached=${cache.isCached(originUrl)}")
            if (!cache.isCached(originUrl)) {
                writeTextResponse(output, 503, "text/plain", "Playback resource not ready", request.method == "HEAD",
                    failure = HlsProxyFailure.OFFLINE_MISS.takeIf { !network.online.value || playback?.downloadOnly == true })
                return
            }
        }
        cache.withResourceLock(originUrl) {
            val cached = cache.cachedResource(originUrl)
            if (cached != null) {
                Log.i(TAG, "serveResource CACHE hit bytes=${cached.length} ${originUrl.takeLast(64)}")
                writeCachedResource(output, cached, range, request.method == "HEAD")
            } else if (network.online.value && playback?.downloadOnly != true) {
                Log.i(TAG, "serveResource CACHE miss FETCH ${originUrl.takeLast(64)}")
                fetchResource(
                    output = output,
                    originUrl = originUrl,
                    headersOnly = request.method == "HEAD",
                    range = range,
                    cacheGeneration = cacheGeneration
                )
            } else {
                writeTextResponse(output, 503, "text/plain", "Resource not cached", request.method == "HEAD",
                    failure = HlsProxyFailure.OFFLINE_MISS)
            }
        }
        if (request.method != "HEAD") parentPlaylist?.let { playlist ->
            scope.launch {
                ingestEngine.classifyCachedSegment(playlist, originUrl)
                if (network.online.value && playback?.downloadOnly != true) ingestEngine.onResourceRequested(playlist, originUrl)
            }
        }
    }

    private fun fetchResource(
        output: OutputStream,
        originUrl: String,
        headersOnly: Boolean,
        range: ByteRange?,
        cacheGeneration: Long
    ) {
        val requestBuilder = Request.Builder().url(originUrl)
        if (headersOnly) {
            requestBuilder.head()
        }
        if (range != null) {
            requestBuilder.header("Range", range.toHeaderValue())
        }
        okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                writeTextResponse(output, response.code, "text/plain", "Resource request failed", headersOnly,
                    failure = HlsProxyFailure.EXPIRED.takeIf { response.code in HlsProxyFailure.expiredStatusCodes })
                return
            }
            val responseBody = response.body
            val contentType = responseBody?.contentType()?.toString() ?: cache.guessContentType(originUrl)
            val contentLength = responseBody?.contentLength()?.takeIf { it >= 0L }
            val statusCode = response.code

            if (range != null || headersOnly || responseBody == null || statusCode != 200) {
                writeBinaryHeaders(
                    output = output,
                    statusCode = statusCode,
                    contentType = contentType,
                    contentLength = contentLength,
                    extraHeaders = response.header("Content-Range")?.let { mapOf("Content-Range" to it) }.orEmpty(),
                    headersOnly = headersOnly
                )
                if (!headersOnly && responseBody != null) {
                    responseBody.byteStream().use { input -> input.copyTo(output) }
                }
                return
            }

            writeBinaryHeaders(
                output = output,
                statusCode = 200,
                contentType = contentType,
                contentLength = responseBody.contentLength().takeIf { it >= 0L },
                headersOnly = false
            )
            responseBody.byteStream().use { input ->
                cache.streamAndCache(originUrl, contentType, input, output,
                    expectedLength = responseBody.contentLength().takeIf { it >= 0 }, expectedGeneration = cacheGeneration)
            }
            // No classify here — L2 is delivery only. L1 drain/download owns fingerprint.
        }
    }

    private fun writeCachedResource(
        output: OutputStream,
        resource: HlsPersistentCache.CachedResource,
        range: ByteRange?,
        headersOnly: Boolean
    ) {
        val resolvedRange = range?.resolve(resource.length)
        if (range != null && resolvedRange == null) {
            writeBinaryHeaders(
                output = output,
                statusCode = 416,
                contentType = "text/plain",
                contentLength = 0L,
                extraHeaders = mapOf("Content-Range" to "bytes */${resource.length}"),
                headersOnly = true
            )
            return
        }
        val statusCode = if (resolvedRange == null) 200 else 206
        val contentLength = resolvedRange?.length ?: resource.length
        val headers = resolvedRange?.let {
            mapOf("Content-Range" to "bytes ${it.start}-${it.end}/${resource.length}")
        }.orEmpty()
        writeBinaryHeaders(
            output = output,
            statusCode = statusCode,
            contentType = resource.contentType,
            contentLength = contentLength,
            extraHeaders = headers,
            headersOnly = headersOnly
        )
        if (headersOnly) return

        resource.openStream(resolvedRange?.start ?: 0L).use { input ->
            var remaining = contentLength
            val buffer = ByteArray(64 * 1024)
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read < 0) throw java.io.IOException("Incomplete cached HLS resource")
                if (read > 0) { output.write(buffer, 0, read); remaining -= read }
            }
        }
        output.flush()
    }

    private fun parseRequest(input: InputStream, isLoopbackClient: Boolean): ProxyRequest? {
        val reader = input.bufferedReader(Charsets.ISO_8859_1)
        val requestLine = reader.readLine() ?: return null
        val requestParts = requestLine.split(" ")
        if (requestParts.size < 2) return null
        val method = requestParts[0].uppercase(Locale.US)
        val rawPath = requestParts[1]
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            val separator = line.indexOf(':')
            if (separator > 0) {
                headers[line.substring(0, separator).trim().lowercase(Locale.US)] =
                    line.substring(separator + 1).trim()
            }
        }

        val path = rawPath.substringBefore('?')
        val query = rawPath.substringAfter('?', missingDelimiterValue = "")
            .split('&')
            .filter { it.isNotBlank() && it.contains('=') }
            .associate { value ->
                val key = value.substringBefore('=')
                val encodedValue = value.substringAfter('=')
                key to URLDecoder.decode(encodedValue, Charsets.UTF_8.name())
            }
        val target = if (isLoopbackClient) {
            HlsProxyTarget.Loopback
        } else {
            HlsProxyTarget.Lan
        }
        return ProxyRequest(method, path, query, headers, target)
    }

    private fun writeTextResponse(
        output: OutputStream,
        statusCode: Int,
        contentType: String,
        body: String,
        headersOnly: Boolean,
        cacheControl: String? = null,
        failure: String? = null
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val extras = buildMap {
            cacheControl?.let { put("Cache-Control", it) }
            failure?.let { put(HlsProxyFailure.HEADER, it) }
        }
        writeBinaryHeaders(
            output = output,
            statusCode = statusCode,
            contentType = contentType,
            contentLength = bytes.size.toLong(),
            extraHeaders = extras,
            headersOnly = headersOnly
        )
        if (!headersOnly) {
            output.write(bytes)
        }
        output.flush()
    }

    private fun writeBinaryHeaders(
        output: OutputStream,
        statusCode: Int,
        contentType: String,
        contentLength: Long?,
        extraHeaders: Map<String, String> = emptyMap(),
        headersOnly: Boolean
    ) {
        val headers = buildString {
            append("HTTP/1.1 ")
            append(statusCode)
            append(' ')
            append(reasonPhrase(statusCode))
            append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Accept-Ranges: bytes\r\n")
            contentLength?.let { append("Content-Length: ").append(it).append("\r\n") }
            extraHeaders.forEach { (name, value) -> append(name).append(": ").append(value).append("\r\n") }
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(headers.toByteArray(Charsets.ISO_8859_1))
        if (headersOnly) output.flush()
    }

    private fun parseRangeHeader(header: String): ByteRange? {
        if (!header.startsWith("bytes=", ignoreCase = true)) return null
        val range = header.removePrefix("bytes=").substringBefore(',')
        val start = range.substringBefore('-', missingDelimiterValue = "").toLongOrNull() ?: return null
        val end = range.substringAfter('-', missingDelimiterValue = "").toLongOrNull()
        return ByteRange(start, end)
    }

    private fun reasonPhrase(statusCode: Int): String {
        return when (statusCode) {
            200 -> "OK"
            206 -> "Partial Content"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            416 -> "Range Not Satisfiable"
            502 -> "Bad Gateway"
            else -> "Proxy Response"
        }
    }

    private fun localIpv4Address(): String? {
        return runCatching {
            NetworkInterface.getNetworkInterfaces()
                .asSequence()
                .filter { it.isUp && !it.isLoopback }
                .sortedBy { networkInterface ->
                    val name = networkInterface.name.lowercase(Locale.US)
                    if (name.startsWith("wlan") || name.startsWith("eth")) 0 else 1
                }
                .flatMap { it.inetAddresses.asSequence() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress }
                ?.hostAddress
        }.getOrNull()
    }

    private fun issueLanAccessToken(): String {
        synchronized(accessTokenLock) {
            val now = System.currentTimeMillis()
            lanAccessTokens.entries.removeAll { it.value <= now }
            return UUID.randomUUID().toString().replace("-", "").also { token ->
                lanAccessTokens[token] = now + LAN_ACCESS_TOKEN_TTL_MS
            }
        }
    }

    private fun isValidLanAccessToken(token: String?): Boolean {
        if (token.isNullOrBlank()) return false
        synchronized(accessTokenLock) {
            val now = System.currentTimeMillis()
            lanAccessTokens.entries.removeAll { it.value <= now }
            return lanAccessTokens[token]?.let { it > now } == true
        }
    }

    private fun Throwable.isClientDisconnect(): Boolean {
        val message = message.orEmpty().lowercase(Locale.US)
        return this is java.net.SocketException &&
            (message.contains("broken pipe") || message.contains("connection reset") || message.contains("socket closed"))
    }

    private data class ProxyRequest(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val target: HlsProxyTarget
    )

    private class ResponseOutput(output: OutputStream) : FilterOutputStream(output) {
        var started = false
            private set

        override fun write(value: Int) {
            started = true
            out.write(value)
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            started = true
            out.write(bytes, offset, length)
        }
    }

    private sealed interface UpstreamManifestResult {
        data class Succeeded(val playlist: String, val fromCache: Boolean = false) : UpstreamManifestResult
        data class Failed(val statusCode: Int, val offline: Boolean = false) : UpstreamManifestResult
    }

    private class PlaybackManifests(val timeline: HlsPlaybackTimeline?, val refreshChildren: Boolean, val offline: Boolean,
                                    val downloadOnly: Boolean, val generation: Long) {
        val renewedManifests = ConcurrentHashMap<String, String>()
    }

    private data class ByteRange(
        val start: Long,
        val requestedEnd: Long?
    ) {
        fun resolve(totalLength: Long): ResolvedByteRange? {
            if (totalLength <= 0L || start >= totalLength) return null
            val end = requestedEnd?.coerceAtMost(totalLength - 1) ?: totalLength - 1
            if (end < start) return null
            return ResolvedByteRange(start, end)
        }

        fun toHeaderValue(): String {
            return "bytes=$start-${requestedEnd ?: ""}"
        }
    }

    private data class ResolvedByteRange(
        val start: Long,
        val end: Long
    ) {
        val length: Long = end - start + 1
    }

    private companion object {
        private const val TAG = "iCinemaHlsDelivery"
        private const val LOOPBACK_HOST = "127.0.0.1"
        private const val BIND_HOST = "0.0.0.0"
        private const val MANIFEST_PATH = "/hls/manifest"
        private const val RESOURCE_PATH = "/hls/resource"
        private const val HLS_CONTENT_TYPE = "application/vnd.apple.mpegurl"
        private const val ACCESS_TOKEN_QUERY = "t"
        private const val SOCKET_TIMEOUT_MS = 30_000
        private const val BACKLOG = 32
        private const val LAN_ACCESS_TOKEN_TTL_MS = 2 * 60 * 60 * 1000L
    }
}
