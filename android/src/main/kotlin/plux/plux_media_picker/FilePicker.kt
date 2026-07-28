package plux.plux_media_picker

import PluxFile
import PluxMediaPickerResult
import PluxMediaPickerResultCode
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding

class FilePicker(val context: Context) {
  private companion object {
    const val TAG = "PluxFilePicker"
  }

  /**
   * `OpenDocument` does not ask for a persistable grant, so the uri would die with the process.
   * The plugin hands the uri to Dart as the only way to read the file, so it must outlive it.
   */
  private class OpenPersistableDocument : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent {
      return super.createIntent(context, input)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    }
  }

  private var activity: ComponentActivity? = null
  private var pickFileLauncher: ActivityResultLauncher<Array<String>>? = null
  private var pendingResult: ((Result<PluxMediaPickerResult>) -> Unit)? = null

  fun onAttachedToActivity(binding: ActivityPluginBinding) {
    activity = binding.activity as? ComponentActivity
      ?: throw IllegalStateException("Activity must extend ComponentActivity to use registerForActivityResult")

    pickFileLauncher = activity?.registerForActivityResult(OpenPersistableDocument()) { uri ->
      handlePickedFile(uri)
    }
  }

  fun onDetachedFromActivity() {
    pickFileLauncher?.unregister()
    pickFileLauncher = null
    activity = null

    // Nothing can complete this call any more, so release the Dart future instead of hanging it.
    complete(PluxMediaPickerResultCode.LOAD_FILE_FAILED, "The picker was detached from the activity")
  }

  fun pickFile(
    allowedExtensions: List<String>,
    callback: (Result<PluxMediaPickerResult>) -> Unit
  ) {
    if (pendingResult != null) {
      callback.invoke(
        Result.success(
          PluxMediaPickerResult(
            emptyList(),
            PluxMediaPickerResultCode.LOAD_FILE_FAILED,
            "Another pickFile call is already in progress"
          )
        )
      )
      return
    }

    val launcher = pickFileLauncher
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

  private fun handlePickedFile(uri: Uri?) {
    // OpenDocument reports a null uri when the picker was closed without a choice.
    if (uri == null) {
      complete(PluxMediaPickerResultCode.SUCCESS, null)
      return
    }

    try {
      context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (err: SecurityException) {
      // Not fatal: the grant still covers the current process.
      Log.w(TAG, "Cannot persist access to $uri", err)
    }

    val info = PluxMediaPickerUtils.getFileInfo(context, uri)
    if (info == null) {
      complete(PluxMediaPickerResultCode.INVALID_FILE, "Cannot read the file behind $uri")
      return
    }

    // The document is left where it is; readFileStream serves its bytes without a copy.
    val file = PluxFile(uri.toString(), "", info.name, info.size)
    pendingResult?.invoke(Result.success(PluxMediaPickerResult(listOf(file), PluxMediaPickerResultCode.SUCCESS)))
    pendingResult = null
  }

  private fun complete(code: PluxMediaPickerResultCode, message: String?) {
    pendingResult?.invoke(Result.success(PluxMediaPickerResult(emptyList(), code, message)))
    pendingResult = null
  }
}