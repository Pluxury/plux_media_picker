package plux.plux_media_picker

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel

/**
 * Owns the event channels created by `readFileStream`.
 *
 * A session is torn down by rebuilding the same channel and clearing its handler, which is all
 * pigeon exposes.
 */
class FileStreamManager(
  private val context: Context,
  private val messenger: BinaryMessenger,
) {
  private companion object {
    const val TAG = "PluxFileStream"
    const val CHANNEL_NAME = "dev.flutter.pigeon.plux_media_picker.PluxEventChannelApi.fileStreamEvents"

    /** How long a registered session may wait for its first `listen` before it is dropped. */
    const val UNUSED_SESSION_TIMEOUT_MS = 60_000L
  }

  private val sessions = mutableSetOf<String>()
  private val mainHandler = Handler(Looper.getMainLooper())

  /**
   * Registers a stream for [handle] and returns [sessionId], or null when the handle is malformed -
   * which the Dart side turns into `fileStreamCreationFailed`. Failures to actually read the
   * bytes are reported on the stream itself.
   */
  fun open(handle: String, sessionId: String, bufferSize: Int): String? {
    val uri = try {
      Uri.parse(handle)
    } catch (err: Exception) {
      Log.w(TAG, "Malformed uri $handle", err)
      return null
    }

    val listener = FileStreamEventListener(
      context = context,
      uri = uri,
      bufferSize = bufferSize,
      onFinished = { close(sessionId) },
    )

    synchronized(sessions) { sessions.add(sessionId) }
    FileStreamEventsStreamHandler.register(messenger, listener, sessionId)

    mainHandler.postDelayed({
      if (listener.wasListened) return@postDelayed
      Log.w(TAG, "Session $sessionId was never listened to, dropping it")
      close(sessionId)
    }, UNUSED_SESSION_TIMEOUT_MS)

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
}
