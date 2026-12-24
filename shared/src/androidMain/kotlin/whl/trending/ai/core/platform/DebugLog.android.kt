package whl.trending.ai.core.platform

import android.util.Log

internal actual fun platformLog(tag: String, message: String) {
    Log.d(tag, message)
}
