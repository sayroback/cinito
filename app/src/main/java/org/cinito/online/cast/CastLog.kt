package org.cinito.online.cast

import android.util.Log
import org.cinito.online.BuildConfig
import org.cinito.online.diagnostics.DiagLevel
import org.cinito.online.diagnostics.DiagSubsystem

internal object CastLog {
    private const val TAG = "CineCast"

    @Volatile
    var diagnosticsSink: ((DiagSubsystem, DiagLevel, String, String, Map<String, String>) -> Unit)? = null

    fun i(area: String, msg: String) {
        val safe = CastSafety.redactTokens("[$area] $msg")
        runCatching { Log.i(TAG, safe) }
        forward(area, DiagLevel.INFO, msg)
    }

    fun w(area: String, msg: String, err: Throwable? = null) {
        val text = if (err != null) "$msg: ${err.javaClass.simpleName}: ${err.message}" else msg
        runCatching {
            if (err != null) Log.w(TAG, CastSafety.redactTokens("[$area] $text"), err)
            else Log.w(TAG, CastSafety.redactTokens("[$area] $text"))
        }
        forward(area, DiagLevel.WARN, text)
    }

    fun e(area: String, msg: String, err: Throwable? = null) {
        val text = if (err != null) "$msg: ${err.javaClass.simpleName}: ${err.message}" else msg
        runCatching {
            if (err != null) Log.e(TAG, CastSafety.redactTokens("[$area] $text"), err)
            else Log.e(TAG, CastSafety.redactTokens("[$area] $text"))
        }
        forward(area, DiagLevel.ERROR, text)
    }

    /** Structured info event: `[area] name k=v k=v`. Values containing whitespace are quoted; null prints as `-`. */
    fun event(area: String, name: String, vararg fields: Pair<String, Any?>) {
        val tail = fields.joinToString(" ") { (key, value) -> "$key=${formatEventValue(value)}" }
        runCatching {
            Log.i(TAG, CastSafety.redactTokens(if (tail.isEmpty()) "[$area] $name" else "[$area] $name $tail"))
        }
        val fieldMap = fields.associate { (k, v) -> k to (v?.toString() ?: "-") }
        forward(area, DiagLevel.INFO, name, fieldMap)
    }

    private fun forward(
        area: String,
        level: DiagLevel,
        message: String,
        fields: Map<String, String> = emptyMap(),
    ) {
        val sink = diagnosticsSink ?: return
        runCatching { sink(subsystemForArea(area), level, area, message, fields) }
    }

    private fun subsystemForArea(area: String): DiagSubsystem = when {
        area.equals("GCast", ignoreCase = true) -> DiagSubsystem.CAST_V2
        area.equals("CAF", ignoreCase = true) -> DiagSubsystem.CAF_RECEIVER
        area.equals("DLNA", ignoreCase = true) -> DiagSubsystem.DLNA
        area.equals("WebOS", ignoreCase = true) || area.equals("SSAP", ignoreCase = true) -> DiagSubsystem.WEBOS
        area.equals("Discovery", ignoreCase = true) -> DiagSubsystem.DISCOVERY
        area.equals("Server", ignoreCase = true) || area.equals("MediaServer", ignoreCase = true) -> DiagSubsystem.MEDIA_SERVER
        else -> DiagSubsystem.APP
    }

    private fun formatEventValue(value: Any?): String {
        if (value == null) return "-"
        val text = value.toString()
        return if (text.isEmpty() || text.any { it.isWhitespace() }) "\"$text\"" else text
    }
}

internal object CastDebugOverrides {
    private fun sysProp(name: String): String? {
        if (!BuildConfig.DEBUG) return null
        return runCatching {
            val cls = Class.forName("android.os.SystemProperties")
            val get = cls.getMethod("get", String::class.java, String::class.java)
            (get.invoke(null, name, "") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    fun hostOverride(): String? = sysProp("debug.cinito.cast_host")

    fun portOverride(): Int? = sysProp("debug.cinito.cast_port")?.toIntOrNull()?.takeIf { it in 1024..65535 }
}
