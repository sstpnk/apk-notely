package tech.stpnk.notely

import android.content.Context
import java.io.File

object LoginCache {
    private fun locations(context: Context): List<File> {
        val profile = File(context.applicationInfo.dataDir, "app_webview")
        return context.cacheDir.listFiles().orEmpty().toList() + context.codeCacheDir.listFiles().orEmpty().toList() + listOf(
            "Default/Cache", "Default/Code Cache", "Default/GPUCache", "GPUCache", "GrShaderCache",
            "Default/Service Worker/CacheStorage", "Default/Service Worker/ScriptCache"
        ).map { File(profile, it) }
    }
    fun clear(context: Context) { locations(context).forEach { it.deleteRecursively() } }
    fun bytes(context: Context): Long = locations(context).sumOf { file ->
        if (file.isDirectory) file.walkTopDown().filter { it.isFile }.sumOf { it.length() } else file.length()
    }
}
