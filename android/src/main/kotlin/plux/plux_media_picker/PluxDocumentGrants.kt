package plux.plux_media_picker

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.edit

/**
 * Remembers the persistable read grants the plugin took for picked documents.
 *
 * `clearCache` gives back exactly what is listed here, so a grant the host app took elsewhere is
 * never touched. The list is stored on disk because a grant outlives the process that took it.
 */
class PluxDocumentGrants(private val context: Context) {

  private companion object {
    const val TAG = "PluxDocumentGrants"
    const val PREFERENCES_NAME = "PluxMediaPickerGrants"
    const val KEY_URIS = "uris"
  }

  private val prefs by lazy { context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE) }

  @Synchronized
  fun remember(uri: Uri) {
    val uris = read().toMutableSet()
    if (!uris.add(uri.toString())) return

    prefs.edit { putStringSet(KEY_URIS, uris) }
  }

  @Synchronized
  fun releaseAll() {
    for (value in read()) {
      try {
        context.contentResolver.releasePersistableUriPermission(
          Uri.parse(value),
          Intent.FLAG_GRANT_READ_URI_PERMISSION
        )
      } catch (err: Exception) {
        Log.w(TAG, "Cannot release access to $value", err)
      }
    }

    prefs.edit { remove(KEY_URIS) }
  }

  private fun read(): Set<String> = prefs.getStringSet(KEY_URIS, null) ?: emptySet()
}
