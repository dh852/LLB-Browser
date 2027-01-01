package android.os

object SystemClock {
    fun uptimeMillis() = shim.System.nanoTime() / 1_000_000
    fun elapsedRealtime() = uptimeMillis()
}

/** Only the state of a page is ever put into it. */
class Bundle { var state: Any? = null }

object Build {
    val SUPPORTED_ABIS = arrayOf("arm64-v8a")
    object VERSION { const val SDK_INT = 36 }
    object VERSION_CODES { const val TIRAMISU = 33; const val O = 26; const val P = 28; const val Q = 29; const val R = 30; const val S = 31 }
}
