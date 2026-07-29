import Flutter
import Foundation

/// Streams the bytes behind a picked url to Flutter.
///
/// Reading happens on a background queue and every chunk is handed to the sink on the main
/// queue, which is the only place an event sink may be touched.
class FileStreamListener: FileStreamEventsStreamHandler {
    /// How many chunks may be waiting on the main queue. Event channels have no backpressure,
    /// so without a bound a fast disk would queue the whole file in memory.
    private static let maxChunksInFlight = 2

    private let url: URL
    private let queue: DispatchQueue
    private let bufferSize: Int
    private let onFinished: () -> Void

    private let inFlight = DispatchSemaphore(value: FileStreamListener.maxChunksInFlight)
    private let lock = NSLock()
    private var cancelledFlag = false

    private var isCancelled: Bool {
        get {
            lock.lock()
            defer { lock.unlock() }
            return cancelledFlag
        }
        set {
            lock.lock()
            defer { lock.unlock() }
            cancelledFlag = newValue
        }
    }

    init(url: URL, queue: DispatchQueue, bufferSize: Int, onFinished: @escaping () -> Void) {
        self.url = url
        self.queue = queue
        self.bufferSize = bufferSize
        self.onFinished = onFinished
    }

    override func onListen(
        withArguments arguments: Any?,
        sink: PigeonEventSink<FileEventData>
    ) {
        isCancelled = false
        queue.async { self.read(into: sink) }
    }

    override func onCancel(withArguments arguments: Any?) {
        // Flutter sends `cancel` after every stream ends, `endOfStream` included, so this - and
        // not the end of the read - is where the session is over. Tearing the channel down any
        // earlier leaves that `cancel` without a handler, which Dart reports as a
        // MissingPluginException.
        isCancelled = true

        // Deferred so the channel replies to the pending `cancel` before its handler disappears,
        // and skipped when a new `listen` arrived in the meantime.
        DispatchQueue.main.async {
            if self.isCancelled {
                self.onFinished()
            }
        }
    }

    private func read(into sink: PigeonEventSink<FileEventData>) {
        // A document opened in place stays outside the sandbox, so access has to be held for
        // as long as the read takes.
        let accessGranted = url.startAccessingSecurityScopedResource()
        defer {
            if accessGranted {
                url.stopAccessingSecurityScopedResource()
            }
        }

        do {
            if url.isFileURL {
                let fileHandle = try FileHandle(forReadingFrom: url)
                defer { try? fileHandle.close() }

                while !isCancelled {
                    guard let chunk = try fileHandle.read(upToCount: bufferSize), !chunk.isEmpty else {
                        break
                    }
                    deliver(chunk, to: sink)
                }
            } else if let stream = InputStream(url: url) {
                var buffer = [UInt8](repeating: 0, count: bufferSize)
                stream.open()
                defer { stream.close() }

                while !isCancelled {
                    let amount = stream.read(&buffer, maxLength: bufferSize)
                    guard amount > 0 else { break }
                    deliver(Data(buffer[..<amount]), to: sink)
                }
            } else {
                finish(sink: sink, errorMessage: "Cannot open \(url)")
                return
            }

            finish(sink: sink, errorMessage: nil)
        } catch {
            finish(sink: sink, errorMessage: error.localizedDescription)
        }
    }

    private func deliver(_ chunk: Data, to sink: PigeonEventSink<FileEventData>) {
        inFlight.wait()

        DispatchQueue.main.async {
            defer { self.inFlight.signal() }
            guard !self.isCancelled else { return }
            sink.success(FileEventData(data: FlutterStandardTypedData(bytes: chunk)))
        }
    }

    /// Ends the Dart stream. The channel itself is dropped later, in `onCancel`.
    private func finish(sink: PigeonEventSink<FileEventData>, errorMessage: String?) {
        DispatchQueue.main.async {
            guard !self.isCancelled else { return }

            if let errorMessage = errorMessage {
                sink.error(code: "read_failed", message: errorMessage, details: nil)
            }
            sink.endOfStream()
        }
    }
}