package dev.vigil.os.backend

/**
 * Logging contract for Vigil. The Android app binds a Logcat-backed sink;
 * JVM modules and tests use the console sink. Never log message bodies or
 * other user content — only event ids, categories and outcomes.
 */
interface VigilLogger {
    fun debug(tag: String, message: String)
    fun info(tag: String, message: String)
    fun warn(tag: String, message: String, throwable: Throwable? = null)
    fun error(tag: String, message: String, throwable: Throwable? = null)
}

/** Stdout sink used by JVM modules and unit tests. */
class ConsoleVigilLogger : VigilLogger {
    override fun debug(tag: String, message: String) = println("D/$tag: $message")
    override fun info(tag: String, message: String) = println("I/$tag: $message")
    override fun warn(tag: String, message: String, throwable: Throwable?) {
        println("W/$tag: $message${throwable?.let { " — $it" } ?: ""}")
    }
    override fun error(tag: String, message: String, throwable: Throwable?) {
        System.err.println("E/$tag: $message${throwable?.let { " — $it" } ?: ""}")
    }
}

/**
 * Fan-out logger that keeps the most recent entries in a bounded ring for
 * the in-app diagnostics view while delegating to the platform sink.
 */
class CompositeVigilLogger(
    private val sinks: List<VigilLogger>,
    private val ringCapacity: Int = 200,
) : VigilLogger {

    data class Entry(val level: Level, val tag: String, val message: String)

    enum class Level { DEBUG, INFO, WARN, ERROR }

    private val ring = ArrayDeque<Entry>(ringCapacity)

    @Synchronized
    fun recentEntries(): List<Entry> = ring.toList()

    private fun record(level: Level, tag: String, message: String) {
        synchronized(ring) {
            if (ring.size >= ringCapacity) ring.removeFirst()
            ring.addLast(Entry(level, tag, message))
        }
    }

    override fun debug(tag: String, message: String) {
        record(Level.DEBUG, tag, message)
        sinks.forEach { it.debug(tag, message) }
    }

    override fun info(tag: String, message: String) {
        record(Level.INFO, tag, message)
        sinks.forEach { it.info(tag, message) }
    }

    override fun warn(tag: String, message: String, throwable: Throwable?) {
        record(Level.WARN, tag, message)
        sinks.forEach { it.warn(tag, message, throwable) }
    }

    override fun error(tag: String, message: String, throwable: Throwable?) {
        record(Level.ERROR, tag, message)
        sinks.forEach { it.error(tag, message, throwable) }
    }
}
