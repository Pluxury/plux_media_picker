package plux.plux_media_picker

import FileStreamEventsStreamHandler
import MessagesPigeonMethodCodec
import android.content.Context
import android.net.Uri
import android.util.Log
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel

/**
 * Owns the event channels created by `readFileStream`.
 *
 * Pigeon can only register a handler, so tearing a session down means rebuilding the same
 * channel and clearing it. Without that every read would leak a channel for the lifetime of
 * the process.
 */
class FileStreamManager(
  private val context: Context,
  private val messenger: BinaryMessenger,
) {
  private companion object {
    const val TAG = "PluxFileStream"
    const val CHANNEL_NAME = "dev.flutter.pigeon.plux_media_picker.PluxEventChannelApi.fileStreamEvents"
  }

  private val sessions = mutableSetOf<String>()

  /**
   * Registers a stream for [uri] and returns [sessionId], or null when the uri cannot be read -
   * which the Dart side turns into `fileStreamCreationFailed`.
   */
  fun open(uri: String, sessionId: String, bufferSize: Int): String? {
    val parsed = try {
      Uri.parse(uri)
    } catch (err: Exception) {
      Log.w(TAG, "Malformed uri $uri", err)
      return null
    }

    // Fail fast while we can still report it, instead of surfacing the error on the stream.
    if (!canRead(parsed)) {
      return null
    }

    val listener = FileStreamEventListener(
      context = context,
      uri = parsed,
      bufferSize = bufferSize,
      onFinished = { close(sessionId) },
    )

    synchronized(sessions) { sessions.add(sessionId) }
    FileStreamEventsStreamHandler.register(messenger, listener, sessionId)
    return sessionId
  }

  /** Drops every channel still registered, e.g. when the engine detaches. */
  fun closeAll() {
    val pending = synchronized(sessions) { sessions.toList() }
    pending.forEach { close(it) }
  }

  private fun close(sessionId: String) {
    val known = synchronized(sessions) { sessions.remove(sessionId) }
    if (!known) {
      return
    }
    EventChannel(messenger, "$CHANNEL_NAME.$sessionId", MessagesPigeonMethodCodec)
      .setStreamHandler(null)
  }

  private fun canRead(uri: Uri): Boolean {
    return try {
      context.contentResolver.openInputStream(uri)?.use { true } ?: false
    } catch (err: Exception) {
      Log.w(TAG, "Cannot open $uri", err)
      false
    }
  }
}