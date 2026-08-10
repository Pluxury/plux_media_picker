import Flutter
import MobileCoreServices
import PhotosUI

public class PluxMediaPickerApiImpl: NSObject, FlutterPlugin, PluxMediaPickerApi {
    public static func register(with registrar: FlutterPluginRegistrar) {
        let messenger = registrar.messenger()
        let instance = PluxMediaPickerApiImpl(binaryMessenger: messenger)
        PluxMediaPickerApiSetup.setUp(binaryMessenger: messenger, api: instance)
        registrar.publish(instance)
    }

    private let registry = PluxFileRegistry()
    private let queue = DispatchQueue(label: "plux_media_picker.copy", qos: .utility)

    private lazy var filePicker = FilePicker(registry: registry)
    private lazy var cameraPicker = CameraPicker(registry: registry)
    private lazy var galleryPicker = GalleryPicker(registry: registry)
    private let fileStreams: FileStreamManager

    init(binaryMessenger: FlutterBinaryMessenger) {
        fileStreams = FileStreamManager(messenger: binaryMessenger, registry: registry)
    }

    public func detachFromEngine(for registrar: FlutterPluginRegistrar) {
        // Every open stream belongs to the engine that is going away.
        fileStreams.closeAll()
    }

    func pickCamera(
        mediaType: PluxMediaType,
        quality: Double,
        completion: @escaping (Result<PluxMediaPickerResult, any Error>) -> Void
    ) {
        cameraPicker
            .pickMedia(
                mediaType: mediaType,
                compressionQuality: quality,
                completion: completion
            )
    }

    /// `asFile` is not used here: a picked item is always adopted into the plugin's cache, so it
    /// already has a `path`.
    func pickGallery(
        maxLimit: Int64,
        quality: Double,
        mediaType: PluxMediaType?,
        asFile: Bool,
        completion: @escaping (Result<PluxMediaPickerResult, any Error>) -> Void
    ) {
        galleryPicker
            .pickMedia(
                maxLimit: maxLimit,
                quality: quality,
                mediaType: mediaType,
                completion: completion
            )
    }

    func pickFiles(
        allowedExtensions: [String],
        maxLimit: Int64,
        completion: @escaping (Result<PluxMediaPickerResult, Error>) -> Void
    ) {
        filePicker.pickFiles(allowedExtensions: allowedExtensions, maxLimit: maxLimit, completion: completion)
    }

    func copyToFile(
        uri: String,
        destinationPath: String,
        source: PluxMediaSource,
        completion: @escaping (Result<PluxMediaPickerResult, Error>) -> Void
    ) {
        guard let sourceUrl = registry.resolve(handle: uri) else {
            completion(
                .success(
                    PluxMediaPickerResult(pluxFiles: [], code: .invalidFile, errorMessage: "Unknown handle \(uri)")
                )
            )
            return
        }

        queue.async { [registry] in
            let origin = sourceUrl
            let destination = URL(fileURLWithPath: destinationPath)

            // A false result is not fatal: a file inside the app container needs no scope at all.
            let accessGranted = origin.startAccessingSecurityScopedResource()
            defer {
                if accessGranted {
                    origin.stopAccessingSecurityScopedResource()
                }
            }

            let result: PluxMediaPickerResult
            do {
                try Utils.copy(from: origin, to: destination)

                let mimeType = Utils.mimeType(of: destination)
                result = PluxMediaPickerResult(
                    pluxFiles: [
                        PluxFile(
                            // The copy is a plain file, so it gets a handle of its own.
                            uri: registry.register(url: destination, securityScoped: false),
                            path: destination.path,
                            name: origin.lastPathComponent,
                            size: Utils.getSizeFromUrl(destination),
                            mimeType: mimeType,
                            type: Utils.mediaType(of: mimeType),
                            source: source
                        )
                    ],
                    code: .success
                )
            } catch {
                try? FileManager.default.removeItem(at: destination)
                result = PluxMediaPickerResult(
                    pluxFiles: [],
                    code: .saveFailed,
                    errorMessage: error.localizedDescription
                )
            }

            DispatchQueue.main.async { completion(.success(result)) }
        }
    }

    func readFileStream(uri: String, sessionId: String, bufferSize: Int64) throws -> String? {
        let size = Int(bufferSize.clamped(to: 1...Int64(Int.max)))
        return fileStreams.open(handle: uri, sessionId: sessionId, bufferSize: size)
    }

    /// Android keeps a result that arrived while its activity was gone; iOS never loses one,
    /// so there is nothing to recover here.
    func getLostFiles() throws -> PluxMediaPickerResult {
        return PluxMediaPickerResult(pluxFiles: [], code: .success)
    }

    /// Drops only what the plugin wrote, plus the handles it handed out. The rest of the
    /// temporary directory belongs to somebody else.
    func clearCache() -> Bool {
        registry.clear()
        return Utils.clearCache()
    }
}

private extension Comparable {
    func clamped(to range: ClosedRange<Self>) -> Self {
        return min(max(self, range.lowerBound), range.upperBound)
    }
}
