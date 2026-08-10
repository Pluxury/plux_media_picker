import UIKit
import UniformTypeIdentifiers

class CameraPicker: NSObject {
    private let registry: PluxFileRegistry

    /// Set before the permission prompt, so a second call is rejected while it is up.
    private var isBusy = false
    private var result: ((Result<PluxMediaPickerResult, Error>) -> Void)?
    private var compressionQuality: Double = 0.8

    init(registry: PluxFileRegistry) {
        self.registry = registry
    }

    func pickMedia(
        mediaType: PluxMediaType,
        compressionQuality: Double,
        completion: @escaping (Result<PluxMediaPickerResult, Error>) -> Void
    ) {
        guard !isBusy else {
            // A pigeon callback must run exactly once, so the pending call is left alone.
            completion(
                .success(
                    PluxMediaPickerResult(
                        pluxFiles: [],
                        code: .loadFileFailed,
                        errorMessage: "Another pickCamera call is already in progress"
                    )
                )
            )
            return
        }

        guard mediaType != .file else {
            completion(
                .success(
                    PluxMediaPickerResult(
                        pluxFiles: [],
                        code: .mediaTypeGetFailed,
                        errorMessage: "The camera records an image or a video"
                    )
                )
            )
            return
        }

        guard Utils.isCameraAvailable() else {
            completion(
                .success(
                    PluxMediaPickerResult(
                        pluxFiles: [],
                        code: .loadFileFailed,
                        errorMessage: "This device has no camera"
                    )
                )
            )
            return
        }

        isBusy = true

        Utils.checkCameraPermission { [weak self] granted in
            guard let self else { return }

            guard granted else {
                self.isBusy = false
                completion(
                    .success(
                        PluxMediaPickerResult(
                            pluxFiles: [],
                            code: .permissionAccessDenied,
                            errorMessage: "Camera permission is not granted"
                        )
                    )
                )
                return
            }

            self.result = completion
            self.compressionQuality = min(max(compressionQuality, 0.0), 1.0)

            let picker = UIImagePickerController()
            picker.sourceType = .camera
            picker.mediaTypes = Utils.getMediaTypes(mediaType)
            picker.videoQuality = .typeHigh
            picker.delegate = self
            picker.allowsEditing = false
            let presentingController = Utils.topViewController()
            presentingController?.present(picker, animated: true, completion: nil)
        }
    }

    private func complete(_ pickerResult: PluxMediaPickerResult) {
        result?(.success(pickerResult))
        result = nil
        isBusy = false
    }
}

extension CameraPicker: UIImagePickerControllerDelegate, UINavigationControllerDelegate {
    func imagePickerController(
        _ picker: UIImagePickerController,
        didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]
    ) {
        picker.dismiss(animated: true) { [weak self] in
            guard let self else { return }

            processCameraPick(info: info) { url, error in
                guard let fileUrl = url else {
                    // Keep the code the failing step reported instead of flattening it.
                    let failure = error ?? (.loadFileFailed, "Failed to get the file url from the picker")
                    self.complete(
                        PluxMediaPickerResult(pluxFiles: [], code: failure.code, errorMessage: failure.message)
                    )
                    return
                }

                let mimeType = Utils.mimeType(of: fileUrl)
                let file = PluxFile(
                    uri: self.registry.register(url: fileUrl, securityScoped: false),
                    path: fileUrl.path,
                    name: fileUrl.lastPathComponent,
                    size: Utils.getSizeFromUrl(fileUrl),
                    mimeType: mimeType,
                    type: Utils.mediaType(of: mimeType),
                    source: .camera
                )
                self.complete(PluxMediaPickerResult(pluxFiles: [file], code: .success))
            }
        }
    }

    public func imagePickerControllerDidCancel(
        _ picker: UIImagePickerController
    ) {
        complete(PluxMediaPickerResult(pluxFiles: [], code: .success))
        picker.dismiss(animated: true)
    }

    private func processCameraPick(
        info: [UIImagePickerController.InfoKey: Any],
        completion: @escaping (_ url: URL?, _ error: PickerFailure?) -> Void
    ) {
        guard let mediaType = info[.mediaType] as? String else {
            completion(nil, (.mediaTypeGetFailed, "Failed to get media type from picker"))
            return
        }

        switch mediaType {
        case UTType.image.identifier:
            // The controller hands over a decoded `UIImage`, so a still always goes through the
            // JPEG encoder and `quality` only sets how hard it squeezes.
            guard let image = info[.originalImage] as? UIImage else {
                completion(nil, (.loadFileFailed, "Could not get the image from the picker"))
                return
            }
            guard let data = image.jpegData(compressionQuality: compressionQuality) else {
                completion(nil, (.compressionFailed, "Image compression error"))
                return
            }

            do {
                completion(try Utils.write(data: data, preferredName: "photo.jpg"), nil)
            } catch {
                completion(nil, (.saveFailed, error.localizedDescription))
            }

        case UTType.movie.identifier:
            guard let videoUrl = info[.mediaURL] as? URL else {
                completion(nil, (.loadFileFailed, "Could not get the video from the picker"))
                return
            }

            do {
                // A recording is never re-encoded, only moved into the plugin's cache.
                completion(try Utils.adoptFile(at: videoUrl, preferredName: nil), nil)
            } catch {
                completion(nil, (.saveFailed, error.localizedDescription))
            }

        default:
            completion(nil, (.mediaTypeGetFailed, "Unsupported media type \(mediaType)"))
        }
    }
}
