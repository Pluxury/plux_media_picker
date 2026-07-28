import Flutter
import Foundation

/// Owns the event channels created by `readFileStream`.
///
/// Pigeon can only register a handler, so tearing a session down means rebuilding the same
/// channel and clearing it. Without that every read would leak a channel for the lifetime of
/// the process.
final class FileStreamManager {
    private static let channelName = "dev.flutter.pigeon.plux_media_picker.PluxEventChannelApi.fileStreamEvents"

    private let messenger: FlutterBinaryMessenger
    private let queue = DispatchQueue(label: "plux_media_picker.file_stream", qos: .utility)
    private let lock = NSLock()
    private var sessions: Set<String> = []

    init(messenger: FlutterBinaryMessenger) {
        self.messenger = messenger
    }

    /// Registers a stream for `uri` and returns the session id, or nil when the url cannot be
    /// read - which the Dart side turns into `fileStreamCreationFailed`.
    func open(uri: String, sessionId: String, bufferSize: Int) -> String? {
        guard let url = URL(string: uri), canRead(url) else {
            return nil
        }

        let listener = FileStreamListener(
            url: url,
            queue: queue,
            bufferSize: bufferSize,
            onFinished: { [weak self] in self?.close(sessionId) }
        )

        lock.lock()
        sessions.insert(sessionId)
        lock.unlock()

        FileStreamEventsStreamHandler.register(
            with: messenger,
            instanceName: sessionId,
            streamHandler: listener
        )

        return sessionId
    }

    /// Drops every channel still registered, e.g. when the engine detaches.
    func closeAll() {
        lock.lock()
        let pending = sessions
        lock.unlock()

        pending.forEach { close($0) }
    }

    private func close(_ sessionId: String) {
        lock.lock()
        let known = sessions.remove(sessionId) != nil
        lock.unlock()

        guard known else { return }

        FlutterEventChannel(
            name: "\(FileStreamManager.channelName).\(sessionId)",
            binaryMessenger: messenger,
            codec: messagesPigeonMethodCodec
        ).setStreamHandler(nil)
    }

    private func canRead(_ url: URL) -> Bool {
        guard url.isFileURL else {
            // Anything else is opened by InputStream when the stream is listened to.
            return true
        }

        let accessGranted = url.startAccessingSecurityScopedResource()
        defer {
            if accessGranted {
                url.stopAccessingSecurityScopedResource()
            }
        }

        return FileManager.default.isReadableFile(atPath: url.path)
    }
}