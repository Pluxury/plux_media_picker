import Flutter
import MobileCoreServices
import PhotosUI

public class PluxMediaPickerApiImpl: NSObject, FlutterPlugin, PluxMediaPickerApi {
    public static func register(with registrar: FlutterPluginRegistrar) {
        let instance = PluxMediaPickerApiImpl()
        let messenger = registrar.messenger()

        PluxMediaPickerApiSetup.setUp(binaryMessenger: messenger, api: instance)
    }

    private lazy var filePicker = FilePicker()
    private lazy var cameraPicker = CameraPicker()
    private lazy var galleryPicker = GalleryPicker()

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


    func pickFile(multipleSelection: Bool, allowedExtensions: [String], completion: @escaping (Result<PluxMediaPickerResult, Error>) -> Void) {
        filePicker.pickFile(multipleSelection: multipleSelection, allowedExtensions: allowedExtensions, completion: completion)
    }

    func getLostFiles() throws -> PluxMediaPickerResult {
        return PluxMediaPickerResult(paths: [], code: .success)
    }

    func clearCache() -> Bool {
        let dir = FileManager.default.temporaryDirectory

        do {
            let files = try FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil, options: [])
            for file in files {
                try FileManager.default.removeItem(at: file)
            }
            return true
        } catch {
            return false
        }
    }
}
