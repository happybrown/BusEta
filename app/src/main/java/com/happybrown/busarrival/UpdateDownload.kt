package com.happybrown.busarrival

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * A newer BusEta fetched by the app for the user to install (same updater as WaveShare):
 * its signed release APK streamed over HTTPS from GitHub into the app's cache
 * (`cacheDir/updates/`), checked, and only then renamed from `.part` to `.apk` so
 * [UpdateInstaller] can hand it to a PackageInstaller session.
 *
 * Nothing is handed to the installer unless all of these hold: the download stayed on GitHub's
 * HTTPS hosts, is exactly the size the release names, its SHA-256 matches the release's
 * published digest (when the release has one), the archive is this package, is newer than the
 * running version (versionCode and versionName), and is signed by the key the running BusEta
 * is. The download can be cancelled at the next chunk, leaving no file behind.
 *
 * [download]'s `cancelled` (true = stop) is the opposite of the stream's `active` (true = keep
 * going): [UpdateStream.activeWhenNotCancelled] turns one into the other. Passing `cancelled`
 * straight to the stream made every download stop before its first chunk (v0.8.1).
 *
 * No coroutines: [download] is a blocking call meant for a background thread; progress is
 * posted to the main thread.
 */
class UpdateDownload(private val context: Context) {

    /** Why an update could not be prepared for install. */
    enum class Failure { DOWNLOAD, VERIFY }

    /**
     * Downloads [release]'s APK into the cache and checks it, reporting [onProgress] (bytes so
     * far, of the whole) on the main thread. Returns the checked `.apk` file, or the reason
     * there is none. [cancelled] is checked before each chunk; when it turns true the download
     * stops and leaves nothing in the cache.
     */
    fun download(
        release: UpdateCheck.Release,
        onProgress: (Long, Long) -> Unit,
        cancelled: () -> Boolean = { false },
    ): Pair<File?, Failure?> {
        val apk = release.apk ?: return null to Failure.DOWNLOAD
        val folder = dir(context).apply { mkdirs() }
        // Only this version's file is kept while it is fetched.
        folder.listFiles()?.forEach { it.delete() }

        // The published SHA-256: in the asset's digest field, the notes, or a .sha256 file.
        val expected: String? = apk.sha256 ?: apk.sha256Url?.let { url ->
            UpdateHttp.get(url, MAX_SHA_BYTES, TIMEOUT_MS)?.let { bytes ->
                UpdateCheck.sha256Of(String(bytes, Charsets.UTF_8), apk.name)
            }
        }
        // A checksum file the release names but cannot be read is a failed download.
        if (expected == null && apk.sha256 == null && apk.sha256Url != null) {
            return null to Failure.DOWNLOAD
        }
        if (cancelled()) return null to Failure.DOWNLOAD

        val part = File(folder, "${apk.name}.part")
        val main = Handler(Looper.getMainLooper())
        var reported = 0L
        val digest = stream(apk.url, apk.size, part, UpdateStream.activeWhenNotCancelled(cancelled)) { read ->
            // A step at a time, not every chunk: each is a post to the main thread.
            if (read - reported >= PROGRESS_STEP || read == apk.size) {
                reported = read
                main.post { onProgress(read, apk.size) }
            }
        }
        if (digest == null) {
            part.delete()
            return null to Failure.DOWNLOAD
        }
        verifyDigest(part, digest, expected)?.let { return null to it }
        if (!isUpdateForThisApp(part)) {
            part.delete()
            return null to Failure.VERIFY
        }

        // Atomic rename: the installer only ever sees a complete, checked .apk.
        val target = File(folder, apk.name)
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) {
            val copied = runCatching {
                part.copyTo(target, overwrite = true)
                part.delete()
                true
            }.getOrDefault(false)
            if (!copied) {
                part.delete()
                target.delete()
                return null to Failure.VERIFY
            }
        }
        return target to null
    }

    /**
     * Streams [url] into [out], [size] bytes exactly, and gives back their SHA-256; null when
     * it could not be had whole: no answer, a redirect off GitHub's HTTPS hosts, another size,
     * more bytes than named, or [active] false.
     */
    private fun stream(
        url: String,
        size: Long,
        out: File,
        active: () -> Boolean,
        onRead: (Long) -> Unit,
    ): ByteArray? {
        if (!UpdateHttp.isAllowedUrl(url)) return null
        var current = url
        var redirects = 0
        var conn: HttpURLConnection? = null
        try {
            while (true) {
                conn?.disconnect()
                val c = (URL(current).openConnection() as HttpURLConnection).apply {
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/octet-stream")
                    setRequestProperty("User-Agent", "BusEta-Android-Updater")
                }
                conn = c
                val code = c.responseCode
                if (code in 300..399) {
                    val location = c.getHeaderField("Location") ?: return null
                    val next = try {
                        URL(URL(current), location).toString()
                    } catch (e: Exception) {
                        return null
                    }
                    if (++redirects > MAX_REDIRECTS) return null
                    if (!UpdateHttp.isAllowedUrl(next)) return null
                    current = next
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) return null
                if (c.url.protocol != "https" || !UpdateHttp.isAllowedUrl(c.url.toString())) return null
                val declared = c.contentLengthLong
                if (declared >= 0 && declared != size) return null
                val result = c.inputStream.use { input ->
                    out.outputStream().use { output ->
                        UpdateStream.copy(input, output, size, active, onRead, CHUNK)
                    }
                }
                return (result as? UpdateStream.Result.Done)?.digest
            }
        } catch (e: Exception) {
            return null
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Whether [file] is this package, newer than the running version (versionCode and
     * versionName), signed by the key the running BusEta is.
     */
    private fun isUpdateForThisApp(file: File): Boolean {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        }
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: return false
        if (archive.packageName != context.packageName) return false
        val installed = try {
            pm.getPackageInfo(context.packageName, flags)
        } catch (e: PackageManager.NameNotFoundException) {
            return false
        }
        if (versionCode(archive) <= versionCode(installed)) return false
        if (!newerVersionName(archive.versionName, installed.versionName)) return false
        val theirs = signers(archive)
        // Signed by the key this one is, or by one it was rotated to from this one's.
        return theirs.isNotEmpty() && theirs.intersect(signers(installed)).isNotEmpty()
    }

    private fun versionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()

    /** The SHA-256 of each certificate [info] is signed with, its rotation history included. */
    private fun signers(info: PackageInfo): Set<String> {
        val certs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val s = info.signingInfo ?: return emptySet()
            if (s.hasMultipleSigners()) s.apkContentsSigners else s.signingCertificateHistory
        } else {
            @Suppress("DEPRECATION") info.signatures
        } ?: return emptySet()
        val sha = MessageDigest.getInstance("SHA-256")
        return certs.map { hex(sha.digest(it.toByteArray())) }.toSet()
    }

    companion object {
        private const val DIR_NAME = "updates"
        private const val TIMEOUT_MS = 15_000
        /** Between two reads of the file: a slow network still moves within this. */
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val CHUNK = 64 * 1024
        private const val PROGRESS_STEP = 128 * 1024L
        private const val MAX_REDIRECTS = 5
        /** "<64 hex>  BusEta-x.y.z-release.apk\n" is under a hundred bytes. */
        private const val MAX_SHA_BYTES = 1024

        /** Where an update's APK waits while it is fetched and checked: the cache, never shared. */
        fun dir(context: Context): File = File(context.cacheDir, DIR_NAME)

        /** Empties the cache folder (cancelled check, failed download, closed dialog). */
        fun clearCache(context: Context) {
            dir(context).listFiles()?.forEach { it.delete() }
        }

        /**
         * At a launch: in the cache, any file of an update no newer than [running] goes, one
         * for a newer version stays, as it may still be waiting to be installed.
         */
        fun clean(context: Context, running: String) {
            dir(context).listFiles()?.forEach { f ->
                val name = f.name
                if (!name.startsWith("BusEta-")) {
                    f.delete()
                    return@forEach
                }
                val version = name.removePrefix("BusEta-")
                    .removeSuffix(".part")
                    .removeSuffix(".apk")
                    .removeSuffix("-release")
                if (UpdateCheck.compare(version, running) <= 0) f.delete()
            }
        }

        fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

        /**
         * Whether a downloaded archive's [archiveName] is newer than the installed
         * [installedName] as dotted versions (e.g. "0.8.0" over "0.7.7").
         */
        fun newerVersionName(archiveName: String?, installedName: String?): Boolean {
            val a = archiveName?.substringBefore('-')?.trim().orEmpty()
            val i = installedName?.substringBefore('-')?.trim().orEmpty()
            if (a.isEmpty() || i.isEmpty()) return false
            return UpdateCheck.compare(a, i) > 0
        }

        /**
         * Checks the downloaded [part]'s raw SHA-256 [digest] against the release's published
         * [expected] hex digest. A mismatch deletes [part] (nothing half-checked stays behind)
         * and returns [Failure.VERIFY]; a match returns null. When the release published no
         * digest at all, size, package name, version and signing key are still checked.
         */
        internal fun verifyDigest(part: File, digest: ByteArray, expected: String?): Failure? {
            if (expected == null) return null
            if (hex(digest).equals(expected, ignoreCase = true)) return null
            part.delete()
            return Failure.VERIFY
        }
    }
}

/**
 * The streaming half of [UpdateDownload]: copies a response body into the cache file while
 * hashing it, asking [active] before every chunk whether it is still wanted.
 *
 * Kept apart from the HTTP connection so the cancel/active wiring can be unit-tested on the JVM:
 * v0.8.1 handed the stream `cancelled` (true = stop) where it expects `active` (true = keep
 * going), so every in-app update download stopped before its first chunk.
 */
internal object UpdateStream {

    sealed class Result {
        /** Exactly `size` bytes were copied; [digest] is their raw SHA-256. */
        class Done(val digest: ByteArray) : Result()
        /** [active] said stop; the partial file is left for the caller to delete. */
        object Cancelled : Result()
        /** The stream held fewer or more bytes than `size`. */
        object WrongSize : Result()
    }

    /**
     * The caller's `cancelled` (true = the user cancelled) as the stream's `active` check
     * (true = keep going). The two are opposites and must never be passed to each other.
     */
    fun activeWhenNotCancelled(cancelled: () -> Boolean): () -> Boolean = { !cancelled() }

    /**
     * Copies exactly [size] bytes from [input] into [output], hashing them with SHA-256 and
     * reporting the running byte count to [onRead]. Before each chunk [active] is asked: when it
     * returns false the copy stops at once with [Result.Cancelled]. Returns [Result.Done] with
     * the digest when exactly [size] bytes were read, [Result.WrongSize] when the stream ended
     * early or carried more than [size] bytes.
     */
    fun copy(
        input: InputStream,
        output: OutputStream,
        size: Long,
        active: () -> Boolean,
        onRead: (Long) -> Unit,
        chunk: Int = 64 * 1024,
    ): Result {
        val digest = MessageDigest.getInstance("SHA-256")
        var read = 0L
        val buf = ByteArray(chunk)
        while (true) {
            if (!active()) return Result.Cancelled
            val n = input.read(buf)
            if (n < 0) break
            read += n
            if (read > size) return Result.WrongSize
            digest.update(buf, 0, n)
            output.write(buf, 0, n)
            onRead(read)
        }
        return if (read == size) Result.Done(digest.digest()) else Result.WrongSize
    }
}
