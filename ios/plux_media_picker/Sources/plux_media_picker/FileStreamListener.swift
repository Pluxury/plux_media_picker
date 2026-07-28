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
        // Only stops the loop; the worker still owns the handle and finishes the teardown.
        isCancelled = true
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

    private func finish(sink: PigeonEventSink<FileEventData>, errorMessage: String?) {
        DispatchQueue.main.async {
            if !self.isCancelled {
                if let errorMessage = errorMessage {
                    sink.error(code: "read_failed", message: errorMessage, details: nil)
                }
                sink.endOfStream()
            }
            // The session is over either way, so the channel must not stay registered.
            self.onFinished()
        }
    }
}