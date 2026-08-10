package plux.plux_media_picker

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Log
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/**
 * Survives the activity being destroyed while a picker is open.
 *
 * Results are stored as JSON rather than as a set of paths, so a recovered file keeps everything
 * a fresh pick carries and stays readable through `readFileStream`.
 */
class PluxMediaPickerCache(private val context: Context) {

  companion object {
    private const val TAG = "PluxMediaPickerCache"
    private const val SHARED_PREFERENCES_NAME = "PluxImagePickerCache"

    private const val KEY_LOST_FILES = "lost_files"
    private const val KEY_PENDING_CAMERA_URI = "pending_camera_media_uri_path"
    private const val KEY_PENDING_CAMERA_PATH = "camera_path"
    private const val KEY_PENDING_CAMERA_TYPE = "type"
    private const val KEY_PENDING_CAMERA_QUALITY = "camera_quality"

    private const val FIELD_URI = "uri"
    private const val FIELD_PATH = "path"
    private const val FIELD_NAME = "name"
    private const val FIELD_SIZE = "size"
    private const val FIELD_MIME_TYPE = "mimeType"
    private const val FIELD_TYPE = "type"
    private const val FIELD_SOURCE = "source"
  }

  private val prefs: SharedPreferences by lazy {
    context.getSharedPreferences(SHARED_PREFERENCES_NAME, Context.MODE_PRIVATE)
  }

  fun savePendingCameraCapture(uri: Uri, path: String, type: PluxMediaType, quality: Double) {
    prefs.edit {
      putString(KEY_PENDING_CAMERA_URI, uri.toString())
      putString(KEY_PENDING_CAMERA_PATH, path)
      putString(KEY_PENDING_CAMERA_TYPE, type.name)
      // Kept on disk as well: after the activity is recreated the requested quality is the
      // only thing left to tell how the capture should be encoded.
      putFloat(KEY_PENDING_CAMERA_QUALITY, quality.toFloat())
    }
  }

  fun clearPendingCameraCapture() {
    prefs.edit {
      remove(KEY_PENDING_CAMERA_URI)
      remove(KEY_PENDING_CAMERA_PATH)
      remove(KEY_PENDING_CAMERA_TYPE)
      remove(KEY_PENDING_CAMERA_QUALITY)
    }
  }

  fun pendingCameraQuality(): Double = prefs.getFloat(KEY_PENDING_CAMERA_QUALITY, 1.0f).toDouble()

  fun pendingCameraUri(): String? = prefs.getString(KEY_PENDING_CAMERA_URI, null)

  fun pendingCameraPath(): String? = prefs.getString(KEY_PENDING_CAMERA_PATH, null)

  fun pendingCameraType(): PluxMediaType {
    val stored = prefs.getString(KEY_PENDING_CAMERA_TYPE, null) ?: return PluxMediaType.IMAGE
    return try {
      PluxMediaType.valueOf(stored)
    } catch (err: IllegalArgumentException) {
      Log.w(TAG, "Unknown pending capture type '$stored'", err)
      PluxMediaType.IMAGE
    }
  }

  /** Called when a pick finished with no Dart call left to answer. */
  fun saveLostFiles(files: List<PluxFile>) {
    if (files.isEmpty()) {
      return
    }

    val array = JSONArray()
    for (file in files) {
      array.put(
        JSONObject()
          .put(FIELD_URI, file.uri)
          .put(FIELD_PATH, file.path)
          .put(FIELD_NAME, file.name)
          .put(FIELD_SIZE, file.size)
          .put(FIELD_MIME_TYPE, file.mimeType)
          .put(FIELD_TYPE, file.type.name)
          .put(FIELD_SOURCE, file.source.name)
      )
    }
    prefs.edit { putString(KEY_LOST_FILES, array.toString()) }
  }

  /** Returns the recovered files and forgets them, so they are reported exactly once. */
  fun takeLostFiles(): List<PluxFile> {
    val stored = prefs.getString(KEY_LOST_FILES, null) ?: return emptyList()
    prefs.edit { remove(KEY_LOST_FILES) }

    return try {
      val array = JSONArray(stored)
      (0 until array.length()).mapNotNull { index ->
        val item = array.optJSONObject(index) ?: return@mapNotNull null
        val mimeType = item.optString(FIELD_MIME_TYPE).ifEmpty { "application/octet-stream" }

        PluxFile(
          uri = item.optString(FIELD_URI),
          path = item.optString(FIELD_PATH).ifEmpty { null },
          name = item.optString(FIELD_NAME),
          size = if (item.isNull(FIELD_SIZE)) null else item.optLong(FIELD_SIZE),
          mimeType = mimeType,
          type = runCatching { PluxMediaType.valueOf(item.optString(FIELD_TYPE)) }
            .getOrElse { PluxMediaPickerUtils.mediaTypeOf(mimeType) },
          source = runCatching { PluxMediaSource.valueOf(item.optString(FIELD_SOURCE)) }
            .getOrDefault(PluxMediaSource.GALLERY),
        )
      }
    } catch (err: Exception) {
      Log.w(TAG, "Cannot read the stored result", err)
      emptyList()
    }
  }

  /**
   * Drops recovered results. A capture that is still in flight is deliberately left alone: the
   * camera is about to come back and the pending state is the only way to answer it.
   */
  fun clearLostFiles() {
    prefs.edit { remove(KEY_LOST_FILES) }
  }
}
