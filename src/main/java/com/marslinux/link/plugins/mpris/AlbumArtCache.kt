/*
 * SPDX-FileCopyrightText: 2017 Matthijs Tijink <matthijstijink@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.marslinux.link.plugins.mpris

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.os.SystemClock
import android.util.Log
import androidx.collection.LruCache
import androidx.core.content.getSystemService
import androidx.core.net.ConnectivityManagerCompat
import androidx.core.net.toUri
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okio.Path.Companion.toOkioPath
import okio.source
import com.marslinux.link.NetworkPacket.Payload
import com.marslinux.link.plugins.mpris.AlbumArtCache.DEVICE_FETCH_SCHEMES
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

internal object AlbumArtCache {
    private const val TAG = "MarsLink/Mpris/AlbumArtCache"

    private val failedUrls = LruCache<String, Boolean>(10)

    private val pendingUrls: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val requestedTransfers = ConcurrentHashMap<String, Long>()

    private const val TRANSFER_REQUEST_TIMEOUT_MS = 30_000L

    private lateinit var imageLoader: ImageLoader

    private lateinit var appContext: Context

    private lateinit var connectivityManager: ConnectivityManager

    private val registeredPlugins = CopyOnWriteArrayList<MprisPlugin>()

    val ALLOWED_SCHEMES = listOf("http", "https", "file", "data")

    private val DEVICE_FETCH_SCHEMES = listOf("file")

    private val cacheScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Synchronized
    fun initializeDiskCache(context: Context) {
        if (this::imageLoader.isInitialized) return
        appContext = context.applicationContext
        connectivityManager = appContext.getSystemService<ConnectivityManager>()!!
        imageLoader = ImageLoader.Builder(appContext)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizeBytes(16L * 1024L * 1024L)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(appContext.cacheDir, "album_art").toOkioPath())
                    .maxSizeBytes(1000L * 1000L * 12L)
                    .build()
            }
            .components {
                add(OkHttpNetworkFetcherFactory())
                add(DeviceAlbumArtFetcher.Factory())
            }
            .build()
    }

    fun registerPlugin(mpris: MprisPlugin) {
        registeredPlugins.add(mpris)
    }

    fun deregisterPlugin(mpris: MprisPlugin) {
        registeredPlugins.remove(mpris)
    }

    fun getAlbumArt(albumUrl: String, plugin: MprisPlugin, player: String): Bitmap? {
        if (albumUrl.isEmpty()) {
            return null
        }
        val url = albumUrl.toUri()

        if (url.scheme !in ALLOWED_SCHEMES) {
            return null
        }

        if (!this::imageLoader.isInitialized) {
            Log.e(TAG, "The cache is not initialized!")
            return null
        }

        getFromMemoryCache(albumUrl)?.let { return it }

        if (failedUrls[albumUrl] != null) {
            return null
        }

        if (albumUrl in pendingUrls) {
            return null
        }

        val fromDevice = url.scheme in DEVICE_FETCH_SCHEMES
        if (fromDevice && !isInDiskCache(albumUrl)) {
            val now = SystemClock.elapsedRealtime()
            var shouldAsk = false
            requestedTransfers.compute(albumUrl) { _, askedAt ->
                if (askedAt != null && now - askedAt < TRANSFER_REQUEST_TIMEOUT_MS) {
                    askedAt
                } else {
                    shouldAsk = true
                    now
                }
            }
            if (shouldAsk && !plugin.askTransferAlbumArt(albumUrl, player)) {
                requestedTransfers.remove(albumUrl)
                failedUrls.put(albumUrl, true)
            }
            return null
        }

        load(albumUrl, fromDevice)
        return null
    }

    private fun getFromMemoryCache(albumUrl: String): Bitmap? {
        return imageLoader.memoryCache?.get(MemoryCache.Key(albumUrl))?.image?.toBitmap()
    }

    private fun isInDiskCache(albumUrl: String): Boolean {
        return try {
            imageLoader.diskCache?.openSnapshot(albumUrl)?.use { true } ?: false
        } catch (e: IOException) {
            Log.e(TAG, "Disk cache problem!", e)
            false
        }
    }

    private fun load(albumUrl: String, fromDevice: Boolean) {
        val isDataUrl = albumUrl.startsWith("data:")
        val metered = ConnectivityManagerCompat.isActiveNetworkMetered(connectivityManager)
        if (!fromDevice && !isDataUrl && metered && !isInDiskCache(albumUrl)) {
            return
        }
        if (!pendingUrls.add(albumUrl)) {
            return
        }
        val request = ImageRequest.Builder(appContext)
            .data(if (fromDevice) DeviceAlbumArt(albumUrl) else albumUrl)
            .memoryCacheKey(albumUrl)
            .diskCacheKey(albumUrl)
            .networkCachePolicy(if (metered) CachePolicy.DISABLED else CachePolicy.ENABLED)
            .diskCachePolicy(if (isDataUrl) CachePolicy.DISABLED else CachePolicy.ENABLED)
            .allowHardware(false)
            .size(1024)
            .precision(Precision.INEXACT)
            .listener(
                onCancel = { pendingUrls.remove(albumUrl) },
                onSuccess = { _, result ->
                    pendingUrls.remove(albumUrl)
                    val albumArt = result.image.toBitmap()
                    for (mpris in registeredPlugins) {
                        mpris.fetchedAlbumArt(albumUrl, albumArt)
                    }
                },
                onError = { _, result ->
                    pendingUrls.remove(albumUrl)
                    Log.d(TAG, "Failed to load album art: $albumUrl", result.throwable)
                    failedUrls.put(albumUrl, true)
                    try {
                        imageLoader.diskCache?.remove(albumUrl)
                    } catch (e: IOException) {
                        Log.e(TAG, "Disk cache problem!", e)
                    }
                },
            )
            .build()
        imageLoader.enqueue(request)
    }

    fun payloadToDiskCache(albumUrl: String, payload: Payload?) {
        if (payload == null) {
            return
        }
        val diskCache = if (this::imageLoader.isInitialized) imageLoader.diskCache else null
        if (diskCache == null) {
            Log.e(TAG, "The disk cache is not initialized!")
            payload.close()
            return
        }
        val url = albumUrl.toUri()
        if (url.scheme !in DEVICE_FETCH_SCHEMES) {
            Log.e(TAG, "Got invalid art url with payload: $albumUrl")
            payload.close()
            return
        }

        val alreadyHandled = getFromMemoryCache(albumUrl) != null || isInDiskCache(albumUrl) || !pendingUrls.add(albumUrl)
        requestedTransfers.remove(albumUrl)
        if (alreadyHandled) {
            payload.close()
            return
        }

        cacheScope.launch {
            var editor: DiskCache.Editor? = null
            var stored = false
            try {
                editor = diskCache.openEditor(albumUrl)
                if (editor == null) {
                    Log.e(TAG, "Two disk cache edits happened at the same time, should be impossible!")
                    return@launch
                }
                val inputStream = payload.inputStream ?: throw IOException("Payload without input stream")
                diskCache.fileSystem.write(editor.data) {
                    inputStream.source().use { writeAll(it) }
                }
                editor.commit()
                stored = true
            } catch (e: Exception) {
                Log.e(TAG, "Failed to receive album art: $albumUrl", e)
                try {
                    editor?.abort()
                } catch (e: Exception) {
                    Log.e(TAG, "Problem with the disk cache", e)
                }
                failedUrls.put(albumUrl, true)
            } finally {
                payload.close()
                pendingUrls.remove(albumUrl)
            }
            if (stored) {
                load(albumUrl, fromDevice = true)
            }
        }
    }

    private class DeviceAlbumArt(val url: String)

    private class DeviceAlbumArtFetcher(private val url: String, private val diskCache: DiskCache) : Fetcher {
        override suspend fun fetch(): FetchResult {
            val snapshot = diskCache.openSnapshot(url) ?: throw IOException("Album art not in the disk cache: $url")
            return SourceFetchResult(
                source = ImageSource(snapshot.data, diskCache.fileSystem, url, snapshot),
                mimeType = null,
                dataSource = DataSource.DISK,
            )
        }

        class Factory : Fetcher.Factory<DeviceAlbumArt> {
            override fun create(data: DeviceAlbumArt, options: Options, imageLoader: ImageLoader): Fetcher? {
                return imageLoader.diskCache?.let { DeviceAlbumArtFetcher(data.url, it) }
            }
        }
    }
}
