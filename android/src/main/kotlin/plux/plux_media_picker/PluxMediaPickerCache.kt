package plux.plux_media_picker

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import java.util.*
import androidx.core.content.edit

internal class ImageMediaCache(private val context: Context) {

  companion object {
    private const val SHARED_PREFERENCES_NAME = "PluxImagePickerCache"

    // Keys for SharedPreferences and the resulting Map
    const val MAP_KEY_PATH_LIST = "path_list"
    const val MAP_KEY_ERROR = "error"

    // Key for internal storage of the path to the temporary camera file
    private const val KEY_PENDING_CAMERA_MEDIA_URI_PATH = "pending_camera_media_uri_path"
  }

  private val prefs: SharedPreferences by lazy {
    context.getSharedPreferences(SHARED_PREFERENCES_NAME, Context.MODE_PRIVATE)
  }

  fun savePendingCameraMediaUriPath(uri: Uri) {
    prefs.edit { putString(KEY_PENDING_CAMERA_MEDIA_URI_PATH, uri.toString()) }
  }

  fun saveResult(paths: List<String>?, errorCode: String?, errorMessage: String?) {
    prefs.edit {
      // Saving paths as a unique set (comma-separated strings)
      if (!paths.isNullOrEmpty()) {
        putStringSet(MAP_KEY_PATH_LIST, paths.toSet())
      } else {
        remove(MAP_KEY_PATH_LIST)
      }
      // Saving the error (if any)
      if (!errorCode.isNullOrEmpty()) {
        putString(MAP_KEY_ERROR, "$errorCode:$errorMessage")
      } else {
        remove(MAP_KEY_ERROR)
      }
    }
  }

  fun clear() {
    prefs.edit { clear() }
  }

  /**
   * Extracts all the saved data and generates a [Map] from it to send to Flutter.
   * The returned card contains the keys:
   * [MAP_KEY_PATH_LIST] – list of paths (ArrayList<String>)
   * [MAP_KEY_ERROR] – String (if there is an error)
   */
  fun getCacheMap(): Map<String, Any?> {
    val map = mutableMapOf<String, Any?>()

    val pathSet = prefs.getStringSet(MAP_KEY_PATH_LIST, emptySet())
    if (pathSet?.isNotEmpty() ?: false) {
      map[MAP_KEY_PATH_LIST] = ArrayList(pathSet)
    }

    val errorStr = prefs.getString(MAP_KEY_ERROR, null)
    if (!errorStr.isNullOrEmpty()) {
      map[MAP_KEY_ERROR] = errorStr
    }

    return map
  }

  fun getPendingCameraMediaUriPath(): String? {
    return prefs.getString(KEY_PENDING_CAMERA_MEDIA_URI_PATH, null)
  }
}
