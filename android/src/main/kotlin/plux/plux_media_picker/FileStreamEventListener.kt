package plux.plux_media_picker

import FileEventData
import FileStreamEventsStreamHandler
import PigeonEventSink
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
 * The read runs on a background thread: doing it on the platform thread would freeze the UI for
 * the whole transfer and, worse, would make cancellation impossible - [onCancel] is delivered on
 * that same thread and could never run.
 */
class FileStreamEventListener(
  private val context: Context,
  private val uri: Uri,
  private val bufferSize: Int,
  private val onFinished: () -> Unit,
) : FileStreamEventsStreamHandler() {

  private companion object {
    const val TAG = "PluxFileStream"

    /**
     * How many chunks may be waiting on the platform thread. Event channels have no
     * backpressure, so without a bound a fast disk would queue the whole file in memory.
     */
    const val MAX_CHUNKS_IN_FLIGHT = 2

    /** Guards against a permanently blocked platform thread. */
    const val DELIVERY_TIMEOUT_SECONDS = 30L
  }

  private val mainHandler = Handler(Looper.getMainLooper())
  private val inFlight = Semaphore(MAX_CHUNKS_IN_FLIGHT)

  @Volatile
  private var cancelled = false

  override fun onListen(p0: Any?, sink: PigeonEventSink<FileEventData>) {
    cancelled = false
    Thread({ read(sink) }, "plux-file-stream").apply { isDaemon = true }.start()
  }

  override fun onCancel(p0: Any?) {
    // Flutter sends `cancel` after every stream ends, `endOfStream` included, so this - and not
    // the end of the read - is where the session is over. Tearing the channel down any earlier
    // leaves that `cancel` without a handler, which Dart reports as a MissingPluginException.
    cancelled = true

    // Posted so the channel replies to the pending `cancel` before its handler disappears, and
    // skipped when a new `listen` arrived in the meantime.
    mainHandler.post {
      if (cancelled) {
        onFinished()
      }
    }
  }

  private fun read(sink: PigeonEventSink<FileEventData>) {
    try {
      // Opened here rather than at registration time: a session nobody listens to must not
      // hold a file descriptor.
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