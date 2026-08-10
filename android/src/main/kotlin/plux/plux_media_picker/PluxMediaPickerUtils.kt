package plux.plux_media_picker

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

object PluxMediaPickerUtils {
  private const val TAG = "PluxMediaPickerUtils"

  private const val CSV_EXTENSION = "csv"
  private const val CSV_MIME_TYPE = "text/csv"

  private const val FALLBACK_MIME_TYPE = "application/octet-stream"

  /** Name of the plugin's own directory inside [Context.getCacheDir]. */
  private const val CACHE_DIR_NAME = "plux_media_picker"

  /** Must match the authority declared in the plugin's manifest. */
  private const val FILE_PROVIDER_SUFFIX = ".pluxmediapicker.fileprovider"

  data class FileInfo(val name: String, val size: Long?)

  /**
   * The media behind a picked uri.
   *
   * [path] is only set when the plugin had to create a file of its own; when the original uri
   * can be read as is, it stays null and no copy is made.
   */
  data class ProcessedMedia(val uri: Uri, val path: String?)

  fun fileProviderAuthority(context: Context): String = context.packageName + FILE_PROVIDER_SUFFIX

  /**
   * The plugin never writes outside this directory, so clearing the cache drops its files
   * without touching the cache of the host app or of other plugins.
   */
  fun cacheDir(context: Context): File {
    val dir = File(context.cacheDir, CACHE_DIR_NAME)
    if (!dir.exists()) {
      dir.mkdirs()
    }
    return dir
  }

  fun getMimeTypes(allowedExtensions: List<String>?): List<String> {
    if (allowedExtensions.isNullOrEmpty()) {
      return listOf("*/*")
    }

    val mimes = ArrayList<String>()
    for (extension in allowedExtensions) {
      val sanitized = extension.removePrefix(".").lowercase()
      val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(sanitized)
      if (mime == null) {
        Log.w(TAG, "Custom file type '$extension' is unsupported and will not be filtered.")
        continue
      }

      mimes.add(mime)
      if (sanitized == CSV_EXTENSION) {
        // Some providers report csv as text/comma-separated-values instead.
        mimes.add(CSV_MIME_TYPE)
      }
    }

    // Nothing could be resolved, so filtering by these types would hide every file.
    return if (mimes.isEmpty()) listOf("*/*") else mimes
  }

  /**
   * Prepares a picked [uri] for Flutter.
   *
   * Only an image below full quality is re-encoded into the cache; videos and full quality images
   * keep their original uri. Runs off the main thread.
   */
  fun processUri(context: Context, uri: Uri, quality: Double): ProcessedMedia {
    val isImage = mimeTypeOf(context, uri, null).startsWith("image/")

    if (!isImage || quality >= 1.0) {
      return ProcessedMedia(uri, null)
    }

    // Compression failed: the original is still perfectly usable.
    val compressed = compressImageToCache(context, uri, quality) ?: return ProcessedMedia(uri, null)

    return ProcessedMedia(Uri.fromFile(compressed), compressed.absolutePath)
  }

  /**
   * The mime type of [uri], asking the provider first and falling back to the extension of
   * [fallbackName] - or of the uri itself - when it does not report one.
   */
  fun mimeTypeOf(context: Context, uri: Uri, fallbackName: String?): String {
    val reported = try {
      context.contentResolver.getType(uri)
    } catch (err: Exception) {
      Log.w(TAG, "Cannot read the mime type of $uri", err)
      null
    }
    if (!reported.isNullOrEmpty()) return reported

    val name = fallbackName ?: uri.lastPathSegment.orEmpty()
    val extension = name.substringAfterLast('.', "").lowercase()
    if (extension.isEmpty()) return FALLBACK_MIME_TYPE

    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: FALLBACK_MIME_TYPE
  }

  fun mediaTypeOf(mimeType: String): PluxMediaType = when {
    mimeType.startsWith("image/") -> PluxMediaType.IMAGE
    mimeType.startsWith("video/") -> PluxMediaType.VIDEO
    else -> PluxMediaType.FILE
  }

  /** Streams the content of [uri] into [destination] without the bytes crossing into Dart. */
  fun copyToFile(context: Context, uri: Uri, destination: File) {
    destination.parentFile?.mkdirs()

    val input = context.contentResolver.openInputStream(uri)
      ?: throw IllegalStateException("Cannot open $uri")

    input.use { source ->
      FileOutputStream(destination).use { target -> source.copyTo(target) }
    }
  }

  fun getFileInfo(context: Context, uri: Uri): FileInfo? {
    return when (uri.scheme) {
      ContentResolver.SCHEME_FILE -> {
        val file = File(uri.path ?: return null)
        FileInfo(file.name, file.length())
      }

      ContentResolver.SCHEME_CONTENT -> {
        val projection = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        try {
          context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return null

            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val name = if (nameIndex != -1 && !cursor.isNull(nameIndex)) {
              cursor.getString(nameIndex)
            } else {
              uri.lastPathSegment ?: ""
            }

            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            val size = if (sizeIndex != -1 && !cursor.isNull(sizeIndex)) {
              cursor.getLong(sizeIndex)
            } else {
              // Not every provider reports SIZE; ask the descriptor instead.
              descriptorLength(context, uri)
            }

            FileInfo(name, size)
          }
        } catch (err: Exception) {
          Log.w(TAG, "Cannot read file info for $uri", err)
          null
        }
      }

      else -> null
    }
  }

  /**
   * Re-encodes [file] in place, so the uri already handed to the camera stays valid.
   *
   * Returns false when the image could not be decoded, leaving the original untouched.
   */
  fun compressImageFileInPlace(file: File, quality: Double): Boolean {
    val bitmap = decodeBitmap { options -> BitmapFactory.decodeFile(file.absolutePath, options) }
      ?: return false

    val rotation = try {
      rotationOf(ExifInterface(file.absolutePath))
    } catch (err: Exception) {
      Log.w(TAG, "Cannot read exif of ${file.name}", err)
      0
    }

    return try {
      writeJpeg(bitmap, rotation, quality, file)
      true
    } catch (err: Exception) {
      Log.w(TAG, "Cannot compress ${file.name}", err)
      false
    } finally {
      bitmap.recycle()
    }
  }

  /** Null rather than zero: an unreported size must not look like an empty file. */
  private fun descriptorLength(context: Context, uri: Uri): Long? {
    return try {
      context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
        descriptor.length.takeIf { it >= 0 }
      }
    } catch (err: Exception) {
      Log.w(TAG, "Cannot measure $uri", err)
      null
    }
  }

  private fun compressImageToCache(context: Context, uri: Uri, quality: Double): File? {
    val bitmap = decodeBitmap { options ->
      context.contentResolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, options)
      }
    } ?: return null

    val output = File(cacheDir(context), "image_${UUID.randomUUID()}.jpg")

    return try {
      writeJpeg(bitmap, readRotation(context, uri), quality, output)
      output
    } catch (err: Exception) {
      Log.w(TAG, "Cannot compress $uri", err)
      output.delete()
      null
    } finally {
      bitmap.recycle()
    }
  }

  /** Decodes at full resolution and steps down only when the device runs out of memory. */
  private fun decodeBitmap(decode: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
    var sampleSize = 1
    while (sampleSize <= 8) {
      try {
        val bitmap = decode(BitmapFactory.Options().apply { inSampleSize = sampleSize })
        if (bitmap != null && sampleSize > 1) {
          Log.w(TAG, "Image decoded with inSampleSize=$sampleSize to fit in memory")
        }
        return bitmap
      } catch (err: OutOfMemoryError) {
        sampleSize *= 2
      } catch (err: Exception) {
        Log.w(TAG, "Cannot decode image", err)
        return null
      }
    }
    return null
  }

  /** Bakes [rotation] into the pixels, because re-encoding drops the exif tag. */
  private fun writeJpeg(bitmap: Bitmap, rotation: Int, quality: Double, output: File) {
    val rotated = if (rotation == 0) {
      bitmap
    } else {
      val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
      Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    try {
      FileOutputStream(output).use { stream ->
        val percent = (quality * 100).toInt().coerceIn(1, 100)
        rotated.compress(Bitmap.CompressFormat.JPEG, percent, stream)
      }
    } finally {
      if (rotated !== bitmap) {
        rotated.recycle()
      }
    }
  }

  private fun readRotation(context: Context, uri: Uri): Int {
    return try {
      context.contentResolver.openInputStream(uri)?.use { stream -> rotationOf(ExifInterface(stream)) } ?: 0
    } catch (err: Exception) {
      Log.w(TAG, "Cannot read exif of $uri", err)
      0
    }
  }

  private fun rotationOf(exif: ExifInterface): Int {
    return when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
      ExifInterface.ORIENTATION_ROTATE_90 -> 90
      ExifInterface.ORIENTATION_ROTATE_180 -> 180
      ExifInterface.ORIENTATION_ROTATE_270 -> 270
      else -> 0
    }
  }
}
