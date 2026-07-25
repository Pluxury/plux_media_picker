package plux.plux_media_picker

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import java.util.*
import androidx.core.content.edit

internal class ImageMediaCache(private val context: Context) {

  companion object {
    private const val SHARED_PREFERENCES_NAME = "PluxImagePickerCache"

    // Ключи для SharedPreferences и результирующей Map
    const val MAP_KEY_PATH_LIST = "path_list"
    const val MAP_KEY_MAX_WIDTH = "max_width"
    const val MAP_KEY_MAX_HEIGHT = "max_height"
    const val MAP_KEY_IMAGE_QUALITY = "image_quality"
    const val MAP_KEY_TYPE = "type"
    const val MAP_KEY_ERROR = "error"

    // Ключи для внутреннего хранения пути к временному файлу камеры
    private const val KEY_PENDING_CAMERA_MEDIA_URI_PATH = "pending_camera_media_uri_path"
  }

  enum class CacheType {
    IMAGE, VIDEO
  }

  data class ImageSelectionOptions(
    val maxWidth: Double? = null,
    val maxHeight: Double? = null,
    val imageQuality: Int = 100
  )

  private val prefs: SharedPreferences by lazy {
    context.getSharedPreferences(SHARED_PREFERENCES_NAME, Context.MODE_PRIVATE)
  }

  fun saveType(type: CacheType) {
    prefs.edit { putString(MAP_KEY_TYPE, type.name.lowercase(Locale.getDefault())) }
  }

  fun saveDimensionWithOutputOptions(options: ImageSelectionOptions) {
    prefs.edit {
      options.maxWidth?.let { putLong(MAP_KEY_MAX_WIDTH, java.lang.Double.doubleToRawLongBits(it)) }
      options.maxHeight?.let {
        putLong(
          MAP_KEY_MAX_HEIGHT,
          java.lang.Double.doubleToRawLongBits(it)
        )
      }
      putInt(MAP_KEY_IMAGE_QUALITY, options.imageQuality)
    }
  }

  fun savePendingCameraMediaUriPath(uri: Uri) {
    prefs.edit { putString(KEY_PENDING_CAMERA_MEDIA_URI_PATH, uri.toString()) }
  }


  fun saveResult(paths: List<String>?, errorCode: String?, errorMessage: String?) {
    prefs.edit {
      // Сохраняем пути как уникальное множество (строки, разделённые запятой)
      if (!paths.isNullOrEmpty()) {
        putStringSet(MAP_KEY_PATH_LIST, paths.toSet())
      } else {
        remove(MAP_KEY_PATH_LIST)
      }
      // Сохраняем ошибку (если есть)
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
   * Извлекает все сохранённые данные и формирует из них [Map] для отправки во Flutter.
   * Возвращаемая карта содержит ключи:
   * [MAP_KEY_PATH_LIST] – список путей (ArrayList<String>)
   * [MAP_KEY_MAX_WIDTH] – Double (если сохранён)
   * [MAP_KEY_MAX_HEIGHT] – Double (если сохранён)
   * [MAP_KEY_IMAGE_QUALITY] – Int (всегда присутствует, по умолчанию 100)
   * [MAP_KEY_TYPE] – String ("image" или "video")
   * [MAP_KEY_ERROR] – String (если есть ошибка)
   */
  fun getCacheMap(): Map<String, Any?> {
    val map = mutableMapOf<String, Any?>()

    // Восстанавливаем пути
    val pathSet = prefs.getStringSet(MAP_KEY_PATH_LIST, emptySet())
    if (pathSet?.isNotEmpty() ?: false) {
      map[MAP_KEY_PATH_LIST] = ArrayList(pathSet)
    }

    // Восстанавливаем размеры
    prefs.getLong(MAP_KEY_MAX_WIDTH, java.lang.Double.doubleToRawLongBits(-1.0)).let {
      if (it != java.lang.Double.doubleToRawLongBits(-1.0)) {
        map[MAP_KEY_MAX_WIDTH] = java.lang.Double.longBitsToDouble(it)
      }
    }
    prefs.getLong(MAP_KEY_MAX_HEIGHT, java.lang.Double.doubleToRawLongBits(-1.0)).let {
      if (it != java.lang.Double.doubleToRawLongBits(-1.0)) {
        map[MAP_KEY_MAX_HEIGHT] = java.lang.Double.longBitsToDouble(it)
      }
    }

    // Качество – всегда сохраняется, если отсутствует – 100
    map[MAP_KEY_IMAGE_QUALITY] = prefs.getInt(MAP_KEY_IMAGE_QUALITY, 100)

    // Тип медиа
    val typeStr = prefs.getString(MAP_KEY_TYPE, CacheType.IMAGE.name.lowercase())
    map[MAP_KEY_TYPE] = typeStr

    // Ошибка
    val errorStr = prefs.getString(MAP_KEY_ERROR, null)
    if (!errorStr.isNullOrEmpty()) {
      map[MAP_KEY_ERROR] = errorStr
    }

    return map
  }

  /**
   * Извлекает сохранённый URI временного файла камеры.
   */
  fun getPendingCameraMediaUriPath(): String? {
    return prefs.getString(KEY_PENDING_CAMERA_MEDIA_URI_PATH, null)
  }
}
