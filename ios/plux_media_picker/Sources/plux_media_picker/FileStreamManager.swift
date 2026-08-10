import Flutter
import Foundation

/// Owns the event channels created by `readFileStream`.
///
/// A session is torn down by rebuilding the same channel and clearing its handler, which is all
/// pigeon exposes.
final class FileStreamManager {
    private static let channelName = "dev.flutter.pigeon.plux_media_picker.PluxEventChannelApi.fileStreamEvents"

    /// How long a registered session may wait for its first `listen` before it is dropped.
    private static let unusedSessionTimeout: TimeInterval = 60

    private let messenger: FlutterBinaryMessenger
    private let registry: PluxFileRegistry
    private let queue = DispatchQueue(label: "plux_media_picker.file_stream", qos: .utility)
    private let lock = NSLock()
    private var sessions: Set<String> = []

    init(messenger: FlutterBinaryMessenger, registry: PluxFileRegistry) {
        self.messenger = messenger
        self.registry = registry
    }

    /// Registers a stream for `handle` and returns the session id, or nil when the handle is
    /// unknown - which the Dart side turns into `fileStreamCreationFailed`. Failures to actually
    /// read the bytes are reported on the stream itself.
    func open(handle: String, sessionId: String, bufferSize: Int) -> String? {
        guard let url = registry.resolve(handle: handle) else {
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

        DispatchQueue.main.asyncAfter(deadline: .now() + FileStreamManager.unusedSessionTimeout) { [weak self] in
            guard !listener.wasListened else { return }
            debugPrint("PluxFileStream: session \(sessionId) was never listened to, dropping it")
            self?.close(sessionId)
        }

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
}
