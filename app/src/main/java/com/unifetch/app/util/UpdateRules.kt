package com.unifetch.app.util

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** What an app update must look like before it is downloaded or installed (pure logic, unit-tested). */
object UpdateRules {
    const val DOWNLOAD_PREFIX = "https://github.com/Obamna1234/UniFetcher/releases/download/"
    const val CHECKSUMS = "SHA256SUMS-Android.txt"
    const val MAX_APK_BYTES = 400L * 1024 * 1024
    const val MAX_CHECKSUM_BYTES = 64L * 1024

    fun isAllowedApkUrl(url: String?): Boolean =
        url != null &&
            url.startsWith(DOWNLOAD_PREFIX) &&
            url.endsWith(".apk") &&
            ".." !in url &&
            url.none { it == '?' || it == '#' || it == '\\' || it == '%' }

    /** Where a download may end up after GitHub's redirects. */
    fun isAllowedFinalUrl(url: String): Boolean {
        if (!url.startsWith("https://")) return false
        val host = url.removePrefix("https://").substringBefore('/').substringBefore('?')
        if ('@' in host || ':' in host) return false
        return host == "github.com" || host.endsWith(".githubusercontent.com")
    }

    /** The release file for this processor, else the universal one. */
    fun chooseApk(names: List<String>, abi: String): String? =
        names.firstOrNull { it.endsWith("-$abi.apk") }
            ?: names.firstOrNull { it.endsWith("-universal.apk") }

    fun sha256For(list: String, name: String): String? =
        list.lineSequence()
            .map { it.trim().split(Regex("\\s+"), limit = 2) }
            .firstOrNull { it.size == 2 && it[1].removePrefix("*") == name }
            ?.first()
            ?.lowercase()
            ?.takeIf { Regex("[0-9a-f]{64}").matches(it) }

    fun sha256(file: File): String? {
        if (!file.isFile) return null
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65_536)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Copies at most [limit] bytes; a longer stream throws. */
    fun copyCapped(input: InputStream, output: OutputStream, limit: Long) {
        val buffer = ByteArray(8_192)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read == -1) return
            total += read
            if (total > limit) throw java.io.IOException("Bigger than expected")
            output.write(buffer, 0, read)
        }
    }
}
