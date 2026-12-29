package webtor.app.local

import android.content.Context

/** Minimal string slot so the store logic is JVM-testable. */
interface LocalStateStorage {
    fun read(): String?
    /** Must be atomic: either the whole payload is stored or the old one stays. */
    fun write(raw: String): Boolean
    fun keepRecovery(raw: String)
}

/**
 * SharedPreferences-backed slot (`local_video_state` / `states`, one `commit()` = atomic).
 * NOT backupable: the backup rules are an allowlist (`settings.xml` only); never add this file.
 */
class PrefsLocalStateStorage(context: Context) : LocalStateStorage {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun read(): String? = prefs.getString(KEY_STATES, null)
    override fun write(raw: String): Boolean = prefs.edit().putString(KEY_STATES, raw).commit()
    override fun keepRecovery(raw: String) {
        prefs.edit().putString("$KEY_STATES-recovery-${System.currentTimeMillis()}", raw).commit()
    }

    companion object {
        const val PREFS_NAME = "local_video_state"
        const val KEY_STATES = "states"
    }
}

/** Versioned JSON list of [LocalVideoState]. A damaged or newer payload is kept as a recovery copy. */
class LocalVideoStateStore(private val storage: LocalStateStorage) {
    constructor(context: Context) : this(PrefsLocalStateStorage(context))

    @Synchronized
    fun load(): List<LocalVideoState> {
        val raw = storage.read() ?: return emptyList()
        return try {
            parseLocalStates(raw)
        } catch (_: LocalStateFormatException) {
            storage.keepRecovery(raw)
            emptyList()
        }
    }

    @Synchronized
    fun save(states: List<LocalVideoState>) {
        check(storage.write(encodeLocalStates(states))) { "Could not save local video state" }
    }

    /** Read-modify-write under the store lock. */
    @Synchronized
    fun update(transform: (List<LocalVideoState>) -> List<LocalVideoState>): List<LocalVideoState> {
        val next = transform(load())
        save(next)
        return next
    }

    @Synchronized
    fun clear() {
        storage.write(encodeLocalStates(emptyList()))
    }
}
