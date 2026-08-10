package plux.plux_media_picker

import android.os.Handler
import android.os.Looper
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Runs decoding, re-encoding and copying off the main thread, and hands results back to it. */
class PluxWorker {
  private val executor: ExecutorService = Executors.newCachedThreadPool { runnable ->
    Thread(runnable, "plux-media-picker").apply { isDaemon = true }
  }

  private val mainHandler = Handler(Looper.getMainLooper())

  fun execute(action: () -> Unit) {
    executor.execute(action)
  }

  fun onMain(action: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) {
      action()
      return
    }
    mainHandler.post(action)
  }

  fun shutdown() {
    executor.shutdown()
  }
}
