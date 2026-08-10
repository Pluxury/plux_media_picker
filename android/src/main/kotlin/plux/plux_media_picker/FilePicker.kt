package plux.plux_media_picker

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding

class FilePicker(
  private val context: Context,
  private val grants: PluxDocumentGrants,
  private val worker: PluxWorker,
) {
  private companion object {
    const val TAG = "PluxFilePicker"

    val PERSISTABLE_READ = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
  }

  /**
   * The stock contracts do not ask for a persistable grant, so the uri would die with the process.
   * The plugin hands the uri to Dart as the only way to read the file, so it must outlive it.
   */
  private class OpenPersistableDocument : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
      super.createIntent(context, input).addFlags(PERSISTABLE_READ)
  }

  private class OpenPersistableDocuments : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
      super.createIntent(context, input).addFlags(PERSISTABLE_READ)
  }

  private var activity: ComponentActivity? = null
  private var pickSingleLauncher: ActivityResultLauncher<Array<String>>? = null
  private var pickMultipleLauncher: ActivityResultLauncher<Array<String>>? = null
  private var pendingResult: ((Result<PluxMediaPickerResult>) -> Unit)? = null
  private var maxItems = 1

  fun onAttachedToActivity(binding: ActivityPluginBinding) {
    activity = binding.activity as? ComponentActivity
      ?: throw IllegalStateException("Activity must extend ComponentActivity to use registerForActivityResult")

    pickSingleLauncher = activity?.registerForActivityResult(OpenPersistableDocument()) { uri ->
      handlePickedFiles(listOfNotNull(uri))
    }

    pickMultipleLauncher = activity?.registerForActivityResult(OpenPersistableDocuments()) { uris ->
      handlePickedFiles(uris)
    }
  }

  fun onDetachedFromActivity() {
    pickSingleLauncher?.unregister()
    pickSingleLauncher = null

    pickMultipleLauncher?.unregister()
    pickMultipleLauncher = null
    activity = null

    // Nothing can complete this call any more, so release the Dart future instead of hanging it.
    complete(PluxMediaPickerResultCode.LOAD_FILE_FAILED, "The picker was detached from the activity")
  }

  fun pickFiles(
    allowedExtensions: List<String>,
    maxLimit: Long,
    callback: (Result<PluxMediaPickerResult>) -> Unit
  ) {
    if (pendingResult != null) {
      callback.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.LOAD_FILE_FAILED,
            "Another pickFiles call is already in progress"
          )
        )
      )
      return
    }

    maxItems = maxLimit.coerceAtLeast(1L).toInt()

    val launcher = if (maxItems == 1) pickSingleLauncher else pickMultipleLauncher
    if (launcher == null) {
      callback.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.LOAD_FILE_FAILED,
            "File launcher not ready"
          )
        )
      )
      return
    }

    pendingResult = callback
    launcher.launch(PluxMediaPickerUtils.getMimeTypes(allowedExtensions).toTypedArray())
  }

  private fun handlePickedFiles(uris: List<Uri>) {
    // The contracts report nothing when the picker was closed without a choice.
    if (uris.isEmpty()) {
      complete(PluxMediaPickerResultCode.SUCCESS, null)
      return
    }

    val callback = pendingResult
    pendingResult = null

    // The document chooser has no item limit of its own, so it is applied here.
    val selected = uris.take(maxItems)

    worker.execute {
      val files = selected.mapNotNull { uri -> toPluxFile(uri) }

      val result = if (files.isEmpty()) {
        PluxMediaPickerResult(
          emptyList(),
          PluxMediaPickerResultCode.INVALID_FILE,
          "Cannot read the file behind ${selected.first()}"
        )
      } else {
        PluxMediaPickerResult(files, PluxMediaPickerResultCode.SUCCESS)
      }

      // A document picked while the activity was gone stays readable thanks to the persistable
      // grant, so there is nothing to adopt - but there is also nobody to answer.
      if (callback == null) {
        return@execute
      }

      worker.onMain { callback.invoke(Result.success(result)) }
    }
  }

  private fun toPluxFile(uri: Uri): PluxFile? {
    try {
      context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
      grants.remember(uri)
    } catch (err: SecurityException) {
      // Not fatal: the grant still covers the current process.
      Log.w(TAG, "Cannot persist access to $uri", err)
    }

    val info = PluxMediaPickerUtils.getFileInfo(context, uri) ?: return null
    val mimeType = PluxMediaPickerUtils.mimeTypeOf(context, uri, info.name)

    // The document is left where it is; readFileStream and copyToFile serve its bytes from there.
    return PluxFile(
      uri = uri.toString(),
      path = null,
      name = info.name,
      size = info.size,
      mimeType = mimeType,
      type = PluxMediaPickerUtils.mediaTypeOf(mimeType),
      source = PluxMediaSource.FILES,
    )
  }

  private fun complete(code: PluxMediaPickerResultCode, message: String?) {
    pendingResult?.invoke(Result.success(PluxMediaPickerResult(emptyList(), code, message)))
    pendingResult = null
  }
}
