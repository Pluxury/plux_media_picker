package plux.plux_media_picker

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.InputStream
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * Streams the bytes behind a picked uri to Flutter.
 *
 * The read runs on a background thread; [onCancel] arrives on the platform thread and stops it.
 */
class FileStreamEventListener(
  private val context: Context,
  private val uri: Uri,
  private val bufferSize: Int,
  private val onFinished: () -> Unit,
) : FileStreamEventsStreamHandler() {

  private companion object {
    const val TAG = "PluxFileStream"

    /** How many chunks may be waiting on the platform thread: event channels have no backpressure. */
    const val MAX_CHUNKS_IN_FLIGHT = 2

    /** Guards against a permanently blocked platform thread. */
    const val DELIVERY_TIMEOUT_SECONDS = 30L
  }

  private val mainHandler = Handler(Looper.getMainLooper())
  private val inFlight = Semaphore(MAX_CHUNKS_IN_FLIGHT)

  @Volatile
  private var cancelled = false

  /** Lets the manager drop a session that nobody ever subscribed to. */
  @Volatile
  var wasListened = false
    private set

  override fun onListen(p0: Any?, sink: PigeonEventSink<FileEventData>) {
    cancelled = false
    wasListened = true
    Thread({ read(sink) }, "plux-file-stream").apply { isDaemon = true }.start()
  }

  override fun onCancel(p0: Any?) {
    // Flutter sends `cancel` after every stream ends, `endOfStream` included, so the session is
    // over here rather than at the end of the read.
    cancelled = true

    // Posted so the channel answers the pending `cancel` first, and skipped when a new `listen`
    // arrived in the meantime.
    mainHandler.post {
      if (cancelled) {
        onFinished()
      }
    }
  }

  private fun read(sink: PigeonEventSink<FileEventData>) {
    try {
      // Opened on the first listen, so an unused session holds no file descriptor.
      val stream: InputStream? = context.contentResolver.openInputStream(uri)
      if (stream == null) {
        finish(sink, errorMessage = "Cannot open $uri")
        return
      }

      stream.use { input ->
        val buffer = ByteArray(bufferSize)
        while (!cancelled) {
          val read = input.read(buffer)
          if (read == -1) {
            break
          }
          if (read > 0) {
            deliver(sink, buffer.copyOf(read))
          }
        }
      }

      finish(sink, errorMessage = null)
    } catch (err: Exception) {
      Log.w(TAG, "Failed to read $uri", err)
      finish(sink, errorMessage = err.message ?: err.javaClass.simpleName)
    }
  }

  /** Event sinks may only be touched on the platform thread. */
  private fun deliver(sink: PigeonEventSink<FileEventData>, chunk: ByteArray) {
    if (!inFlight.tryAcquire(DELIVERY_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
      throw IllegalStateException("Timed out delivering a chunk to Flutter")
    }

    mainHandler.post {
      try {
        if (!cancelled) {
          sink.success(FileEventData(chunk))
        }
      } finally {
        inFlight.release()
      }
    }
  }

  /** Ends the Dart stream. The channel itself is dropped later, in [onCancel]. */
  private fun finish(sink: PigeonEventSink<FileEventData>, errorMessage: String?) {
    mainHandler.post {
      if (!cancelled) {
        if (errorMessage != null) {
          sink.error("read_failed", errorMessage, null)
        }
        sink.endOfStream()
      }
    }
  }
}