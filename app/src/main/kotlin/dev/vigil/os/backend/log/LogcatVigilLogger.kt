package dev.vigil.os.backend.log

import android.util.Log
import dev.vigil.os.backend.VigilLogger

/** Logcat-backed logger sink. Only metadata is ever logged, never content. */
class LogcatVigilLogger : VigilLogger {

    override fun debug(tag: String, message: String) {
        Log.d(TAG_PREFIX + tag, message)
    }

    override fun info(tag: String, message: String) {
        Log.i(TAG_PREFIX + tag, message)
    }

    override fun warn(tag: String, message: String, throwable: Throwable?) {
        Log.w(TAG_PREFIX + tag, message, throwable)
    }

    override fun error(tag: String, message: String, throwable: Throwable?) {
        Log.e(TAG_PREFIX + tag, message, throwable)
    }

    private companion object {
        const val TAG_PREFIX = "Vigil."
    }
}
