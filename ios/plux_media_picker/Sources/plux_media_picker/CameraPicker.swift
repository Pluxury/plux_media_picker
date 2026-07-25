import UIKit
import UniformTypeIdentifiers

class CameraPicker: NSObject {
    private var result: ((Result<PluxMediaPickerResult, Error>) -> Void)?
    private var compressionQuality: Double = 0.8

    func pickMedia(mediaType: CameraMediaType, compressionQuality: Double, completion: @escaping (Result<PluxMediaPickerResult, Error>) -> Void) {
        Utils.checkCameraPermission { granted in
            if granted {
                self.result = completion
                self.compressionQuality = compressionQuality

                let picker = UIImagePickerController()
                picker.sourceType = .camera
                picker.mediaTypes = Utils.getMediaTypes(mediaType)
                picker.videoQuality = .typeIFrame1280x720
                picker.delegate = self
                picker.allowsEditing = false
                let presentingController = Utils.topViewController()
                presentingController?.present(picker, animated: true, completion: nil)
            } else {
                completion(
                    .success(
                        PluxMediaPickerResult(
                            paths: [],
                            code: .permissionAccessDenied,
                            errorMessage: "Camera permission is not granted"
                        )
                    )
                )
            }
        }
    }
}

extension CameraPicker: UIImagePickerControllerDelegate, UINavigationControllerDelegate {
    public func imagePickerController(
        _ picker: UIImagePickerController,
        didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]
    ) {
        picker.dismiss(animated: true) { [weak self] in
            guard let self else { return }

            processCameraPick(info: info) { path, error in
                let finalResult: PluxMediaPickerResult
                if let error = error {
                    finalResult = PluxMediaPickerResult(
                        paths: [],
                        code: error.code,
                        errorMessage: error.message
                    )
                } else {
                    finalResult = PluxMediaPickerResult(
                        paths: [path ?? ""],
                        code: .success
                    )
                }

                self.result?(.success(finalResult))
            }
        }
    }

    public func imagePickerControllerDidCancel(
        _ picker: UIImagePickerController
    ) {
        result?(.success(PluxMediaPickerResult(paths: [], code: .success)))
        result = nil
        picker.dismiss(animated: true)
    }

    private func processCameraPick(info: [UIImagePickerController.InfoKey: Any], completion: @escaping (_ path: String?, _ error: (code: PluxMediaPickerResultCode, message: String)?) -> Void) {
        guard let mediaType = info[.mediaType] as? String else {
            completion(nil, (.mediaTypeGetFailed, "Failed to get media type from picker"))
            return
        }

        switch mediaType {
        case UTType.image.identifier:
            if let image = info[.originalImage] as? UIImage {
                Utils.saveImageToTempFolder(
                    image: image,
                    compressionQuality: compressionQuality,
                    completion: completion
                )
            } else {
                completion(nil, (.loadFileFailed, "Could not get image from picker"))
            }
        case UTType.movie.identifier:
            if let videoUrl = info[.mediaURL] as? URL {
                /// The video from the camera is saved to the temp folder by the picker
                completion(videoUrl.path, nil)
            } else {
                completion(nil, (.loadFileFailed, "Could not get image from picker"))
            }
        default:
            break
        }
    }
}
