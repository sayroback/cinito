package webtor.app.local

import android.content.Context

/**
 * Extra read-only folders and the volume-root acknowledgements of each one. Own SharedPreferences file
 * (`local_roots`): NOT backupable (the backup rules are an allowlist) because grants do not survive a reinstall.
 */
class LocalRootsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun extraUris(): List<String> = parseExtraRoots(prefs.getString(KEY_EXTRA, null))

    @Synchronized
    fun saveExtraUris(uris: List<String>) {
        prefs.edit().putString(KEY_EXTRA, encodeExtraRoots(uris)).commit()
    }

    @Synchronized
    fun acknowledgedIds(): Set<String> = prefs.getStringSet(KEY_ACK, emptySet()).orEmpty().toSet()

    @Synchronized
    fun acknowledge(rootId: String) {
        prefs.edit().putStringSet(KEY_ACK, acknowledgedIds() + rootId).commit()
    }

    @Synchronized
    fun forgetAck(rootId: String) {
        prefs.edit().putStringSet(KEY_ACK, acknowledgedIds() - rootId).commit()
    }

    /** «Borrar todo»: forgets the folders (the caller releases the grants first). */
    @Synchronized
    fun clear() {
        prefs.edit().clear().commit()
    }

    companion object {
        const val PREFS_NAME = "local_roots"
        private const val KEY_EXTRA = "extra"
        private const val KEY_ACK = "ack"
    }
}
