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

    private lazy var filePicker = FilePicker()
    private lazy var cameraPicker = CameraPicker()
    private lazy var galleryPicker = GalleryPicker()
    private let fileStreams: FileStreamManager

    init(binaryMessenger: FlutterBinaryMessenger) {
        fileStreams = FileStreamManager(messenger: binaryMessenger)
    }

    public func detachFromEngine(for registrar: FlutterPluginRegistrar) {
        // Every open stream belongs to the engine that is going away.
        fileStreams.closeAll()
    }

    func pickCamera(
        mediaType: CameraMediaType,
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

    func pickGallery(
        maxLimit: Int64,
        quality: Double,
        completion: @escaping (Result<PluxMediaPickerResult, any Error>) -> Void
    ) {
        galleryPicker
            .pickMedia(
                maxLimit: maxLimit,
                quality: quality,
                completion: completion
            )
    }

    func pickFile(allowedExtensions: [String], completion: @escaping (Result<PluxMediaPickerResult, Error>) -> Void) {
        filePicker.pickFile(allowedExtensions: allowedExtensions, completion: completion)
    }

    func readFileStream(uri: String, sessionId: String, bufferSize: Int64) throws -> String? {
        let size = Int(bufferSize.clamped(to: 1...Int64(Int.max)))
        return fileStreams.open(uri: uri, sessionId: sessionId, bufferSize: size)
    }

    /// Android keeps a result that arrived while its activity was gone; iOS never loses one,
    /// so there is nothing to recover here.
    func getLostFiles() throws -> PluxMediaPickerResult {
        return PluxMediaPickerResult(pluxFiles: [], code: .success)
    }

    /// Drops only what the plugin wrote. The rest of the temporary directory belongs to
    /// somebody else.
    func clearCache() -> Bool {
        return Utils.clearCache()
    }
}

private extension Comparable {
    func clamped(to range: ClosedRange<Self>) -> Self {
        return min(max(self, range.lowerBound), range.upperBound)
    }
}