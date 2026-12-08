package dev.vigil.os.appsecurity

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Persistent [BaselineStore]: app-behavior fingerprints survive restarts so
 * "unusual activity" is detected against real history, not the process
 * lifetime. Atomic writes (tmp + rename) prevent corruption on crash.
 *
 * Stored under the app-private files dir — never backed up (backup rules
 * exclude the whole files dir already).
 */
class FileBaselineStore(
    private val directory: File,
    private val fileName: String = "app-baselines.json",
) : BaselineStore {

    @Serializable
    private data class Entry(val pkg: String, val fp: String)

    private val json = Json { ignoreUnknownKeys = true }
    private val cache = LinkedHashMap<String, String>()

    init {
        runCatching { loadFromDisk() }
    }

    private fun loadFromDisk() {
        val f = File(directory, fileName)
        if (!f.exists()) return
        val entries = json.decodeFromString<List<Entry>>(f.readText())
        synchronized(cache) {
            cache.clear()
            entries.forEach { cache[it.pkg] = it.fp }
        }
    }

    override fun fingerprintFor(packageName: String): String? = synchronized(cache) { cache[packageName] }

    override fun size(): Int = synchronized(cache) { cache.size }

    override fun setFingerprint(packageName: String, fingerprint: String) {
        val entries: Map<String, String> = synchronized(cache) {
            cache[packageName] = fingerprint
            cache.toMap()
        }
        // Write-through: callers are already on a background dispatcher (the
        // scan coroutine), and the payload is tiny. Synchronous writes keep
        // durability deterministic — no window where a crash forgets history.
        // Failure keeps the in-memory value so behavior is at worst "baseline
        // forgotten", never a wrong verdict.
        runCatching { write(entries) }
    }

    private fun write(entries: Map<String, String>) {
        val payload = json.encodeToString(entries.map { Entry(it.key, it.value) })
        val tmp = File(directory, "$fileName.tmp")
        tmp.writeText(payload)
        val dst = File(directory, fileName)
        if (!tmp.renameTo(dst)) {
            dst.writeText(payload)
            tmp.delete()
        }
    }

    private companion object {
        @Suppress("unused")
        private const val UNUSED = 0 // (kept for parity with future async stores)
    }
}
