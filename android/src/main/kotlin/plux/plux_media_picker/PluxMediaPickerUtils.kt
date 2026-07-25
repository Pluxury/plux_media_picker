package plux.plux_media_picker

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream

object PluxMediaPickerUtils {
  private const val TAG = "PluxMediaPickerUtils"

  private const val CSV_EXTENSION = "csv"
  private const val CSV_MIME_TYPE = "text/csv"

  fun getMimeTypes(allowedExtensions: List<String>?): List<String> {
    if (allowedExtensions.isNullOrEmpty()) {
      return ArrayList(listOf("*/*"))
    }

    val mimes = ArrayList<String>()

    for (i in allowedExtensions.indices) {
      val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
        allowedExtensions[i]
      )
      if (mime == null) {
        Log.w(
          TAG,
          "Custom file type '" + allowedExtensions[i] + "' is unsupported and will not be filtered."
        )
        return ArrayList(listOf("*/*"))
      }

      mimes.add(mime)
      if (allowedExtensions[i] == CSV_EXTENSION) {
        // Add the standard CSV mime type.
        mimes.add(CSV_MIME_TYPE)
      }
    }
    Log.d(
      TAG,
      "Custom file types are $allowedExtensions. The mime types were detected as $mimes."
    )
    return mimes
  }

  fun getPathFromUri(context: Context, uri: Uri, quality: Double): String? {
    val scheme = uri.scheme
    return when (scheme) {
      "file" -> getContentPath(context, uri, quality)
      "content" -> getContentPath(context, uri, quality)
      else -> null
    }
  }

  private fun getRotationAngleFromUri(context: Context, uri: Uri): Int {
    return try {
      val inputStream = context.contentResolver.openInputStream(uri)
      val exif = ExifInterface(inputStream!!)
      inputStream.close()
      val orientation = exif.getAttributeInt(
        ExifInterface.TAG_ORIENTATION,
        ExifInterface.ORIENTATION_NORMAL
      )
      when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90
        ExifInterface.ORIENTATION_ROTATE_180 -> 180
        ExifInterface.ORIENTATION_ROTATE_270 -> 270
        else -> 0
      }
    } catch (e: Exception) {
      e.printStackTrace()
      0
    }
  }

  private fun getContentPath(context: Context, uri: Uri, quality: Double): String? {
    val resolver: ContentResolver = context.contentResolver
    val projection = arrayOf(
      MediaStore.MediaColumns.DATA,
      MediaStore.MediaColumns.DISPLAY_NAME
    )

    var cursor: Cursor? = null
    try {
      cursor = resolver.query(uri, projection, null, null, null)
      if (cursor != null && cursor.moveToFirst()) {
        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        val fileName = if (nameIndex != -1) cursor.getString(nameIndex) else null
        return copyUriToCache(context, uri, fileName, quality)
      }
    } catch (e: Exception) {
      e.printStackTrace()
    } finally {
      cursor?.close()
    }

    // Trying to copy without a file name
    return copyUriToCache(context, uri, null, quality)
  }

  private fun copyUriToCache(context: Context, uri: Uri, fileName: String?, currentQuality: Double): String? {
    return try {
      val resolver = context.contentResolver
      val mimeType = resolver.getType(uri)
      val isImage = mimeType?.startsWith("image/") ?: false

      if (isImage && currentQuality < 1.0) {
        compressImageToCache(context, uri, fileName, currentQuality)
      } else {
        copyFileToCache(context, uri, fileName)
      }
    } catch (e: Exception) {
      e.printStackTrace()
      null
    }
  }

  private fun compressImageToCache(
    context: Context,
    uri: Uri,
    fileName: String?,
    quality: Double
  ): String? {
    return try {
      val inputStream = context.contentResolver.openInputStream(uri) ?: return null
      val originalBitmap = BitmapFactory.decodeStream(inputStream)
      inputStream.close()

      if (originalBitmap == null) {
        // Не удалось декодировать – пробуем скопировать оригинал
        return copyFileToCache(context, uri, fileName)
      }

      // Учитываем ориентацию
      val rotationAngle = getRotationAngleFromUri(context, uri)
      val rotatedBitmap = if (rotationAngle != 0) {
        val matrix = Matrix()
        matrix.postRotate(rotationAngle.toFloat())
        Bitmap.createBitmap(
          originalBitmap,
          0,
          0,
          originalBitmap.width,
          originalBitmap.height,
          matrix,
          true
        )
      } else {
        originalBitmap
      }

      val cacheDir = context.cacheDir
      val safeName =
        fileName?.takeIf { it.isNotBlank() } ?: "compressed_${System.currentTimeMillis()}.jpg"
      // Adding an extension .jpg, if there is none
      val outputFileName = if (safeName.contains('.')) safeName else "$safeName.jpg"
      val outputFile = File(cacheDir, outputFileName)

      FileOutputStream(outputFile).use { outputStream ->
        // Quality from 0 to 100
        val qualityPercent = (quality * 100).toInt()
        rotatedBitmap.compress(Bitmap.CompressFormat.JPEG, qualityPercent, outputStream)
      }

      if (rotatedBitmap != originalBitmap) {
        rotatedBitmap.recycle()
      }
      originalBitmap.recycle()

      outputFile.absolutePath
    } catch (e: Exception) {
      e.printStackTrace()
      null
    }
  }

  private fun copyFileToCache(context: Context, uri: Uri, fileName: String?): String? {
    return try {
      val inputStream = context.contentResolver.openInputStream(uri) ?: return null
      val cacheDir = context.cacheDir
      val safeName =
        fileName?.takeIf { it.isNotBlank() } ?: "temp_media_${System.currentTimeMillis()}"
      val outputFile = File(cacheDir, safeName)
      outputFile.outputStream().use { output ->
        inputStream.copyTo(output)
      }
      outputFile.absolutePath
    } catch (e: Exception) {
      e.printStackTrace()
      null
    }
  }
}
