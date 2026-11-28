package app.veil.download

import app.veil.R
import app.veil.core.tr
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import app.veil.browser.Resource
import app.veil.browser.ResourceKind
import app.veil.ui.decodePreviewImage
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Visible-row thumbnails share a bounded memory cache and never create download files. */
class ResourceThumbnails(private val fetcher: Fetcher, private val planner: MediaPlanner) : Closeable {
    private val slots = Semaphore(2)
    private val sessions = ConcurrentHashMap.newKeySet<ResourceSession>()
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    @Volatile private var closed = false

    suspend fun load(resource: Resource): Bitmap? {
        if (resource.kind != ResourceKind.IMAGE && resource.kind != ResourceKind.VIDEO) return null
        val key = resource.url + resource.headers.hashCode()
        cache.get(key)?.let { return it }
        return slots.withPermit {
            currentCoroutineContext().ensureActive()
            check(!closed)
            val session = ResourceSession(fetcher, resource)
            sessions += session
            val cancellation = CoroutineScope(currentCoroutineContext()).launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { session.close() }
            }
            try {
                withContext(Dispatchers.IO) {
                    if (resource.kind == ResourceKind.IMAGE) {
                        val bytes = read(session, resource.url, limit = 16 * 1024 * 1024)
                        try { decodePreviewImage({ ByteArrayInputStream(bytes) }, 256) } finally { bytes.fill(0) }
                    } else if (resource.playlist) {
                        val plan = planner.load(session.owner, resource, "")
                        val track = plan.choose("").tracks.firstOrNull { it.id != "a" } ?: return@withContext null
                        val segment = track.segments.firstOrNull() ?: return@withContext null
                        suspend fun bytes(part: RemoteSegment): ByteArray {
                            val data = read(session, part.url, part.offset, part.length, 8 * 1024 * 1024)
                            val keyUrl = part.keyUrl ?: return data
                            var secret = byteArrayOf()
                            try {
                                secret = read(session, keyUrl, limit = 16)
                                require(secret.size == 16)
                                return Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
                                    init(Cipher.DECRYPT_MODE, SecretKeySpec(secret, "AES"), IvParameterSpec(part.iv ?: error("iv")))
                                }.doFinal(data)
                            } finally { secret.fill(0); data.fill(0) }
                        }
                        val init = segment.init?.let { bytes(it) } ?: byteArrayOf()
                        try {
                            val media = bytes(segment)
                            try {
                                val joined = init + media
                                try { memoryFrame(joined) } finally { joined.fill(0) }
                            } finally { media.fill(0) }
                        } finally { init.fill(0) }
                    } else remoteFrame(session)
                }?.also { if (!closed) cache.put(key, it) }
            } finally { cancellation.cancel(); session.close(); sessions -= session }
        }
    }

    private suspend fun read(session: ResourceSession, url: String, offset: Long = 0, length: Long = -1, limit: Int): ByteArray {
        val end = if (length > 0) offset + length - 1 else null
        val response = session.response(url, offset.takeIf { length > 0 }, end)
        try {
            if (length > limit || (response.header("Content-Length")?.toLongOrNull() ?: 0) > limit) throw DownloadFailure(tr(R.string.ui_resource_is_too_large))
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            try { while (true) {
                currentCoroutineContext().ensureActive()
                val n = response.body.read(buffer); if (n < 0) break
                if (out.size() + n > limit) throw DownloadFailure(tr(R.string.ui_resource_is_too_large))
                out.write(buffer, 0, n)
            } } finally { buffer.fill(0) }
            return out.toByteArray()
        } finally { session.fetcher.release(session.owner, response) }
    }

    private fun memoryFrame(bytes: ByteArray): Bitmap? = frame(object : MediaDataSource() {
        override fun getSize() = bytes.size.toLong()
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            if (position >= bytes.size) return -1
            val n = minOf(size.toLong(), bytes.size - position).toInt()
            bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + n); return n
        }
        override fun close() { }
    })

    private fun remoteFrame(session: ResourceSession): Bitmap? {
        var size = session.resource.size
        var used = 0L
        var requests = 0
        return frame(object : MediaDataSource() {
            override fun getSize(): Long {
                if (size < 0) runBlocking {
                    val response = session.response(start = 0, end = 0)
                    try { size = response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                        ?: response.header("Content-Length")?.toLongOrNull() ?: -1 }
                    finally { session.fetcher.release(session.owner, response) }
                }
                return size
            }
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, count: Int): Int = runBlocking {
                if (count == 0) return@runBlocking 0
                if (size >= 0 && position >= size) return@runBlocking -1
                if (++requests > 96 || used > 8 * 1024 * 1024) throw DownloadFailure(tr(R.string.ui_resource_is_too_large))
                val wanted = minOf(count, 256 * 1024)
                val response = session.response(start = position, end = position + wanted - 1)
                try {
                    if (response.status != 206 && position > 0) throw DownloadFailure(tr(R.string.ui_seeking_is_not_supported))
                    val begin = response.header("Content-Range")?.substringAfter("bytes ")?.substringBefore('-')?.toLongOrNull()
                    if (response.status == 206 && begin != position) throw DownloadFailure(tr(R.string.ui_invalid_range))
                    response.body.read(buffer, offset, wanted).also { if (it > 0) used += it }
                } finally { session.fetcher.release(session.owner, response) }
            }
            override fun close() { }
        })
    }

    private fun frame(source: MediaDataSource): Bitmap? = source.use {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(source)
            val image = if (Build.VERSION.SDK_INT >= 27) retriever.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 256, 256)
                else retriever.getFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (image != null && maxOf(image.width, image.height) > 256) {
                val factor = 256f / maxOf(image.width, image.height)
                Bitmap.createScaledBitmap(image, (image.width * factor).toInt().coerceAtLeast(1), (image.height * factor).toInt().coerceAtLeast(1), true).also { image.recycle() }
            } else image
        } finally { retriever.release() }
    }

    override fun close() { closed = true; sessions.toList().forEach { it.close() }; cache.evictAll() }
}
