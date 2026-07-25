import PhotosUI

class GalleryPicker {
    private var result: ((Result<PluxMediaPickerResult, Error>) -> Void)?
    private var compressionQuality: Double = 0.8

    func pickMedia(maxLimit: Int64, quality: Double, completion: @escaping (Result<PluxMediaPickerResult, Error>) -> Void) {
        result = completion
        compressionQuality = quality

        var configuration = PHPickerConfiguration()
        configuration.filter = .any(of: [.images, .videos])
        configuration.preferredAssetRepresentationMode = .current
        configuration.selectionLimit = Int(maxLimit)

        let picker = PHPickerViewController(configuration: configuration)
        picker.delegate = self
        let topViewController = Utils.topViewController()
        topViewController?.present(picker, animated: true, completion: nil)
    }
}

extension GalleryPicker: PHPickerViewControllerDelegate {
    func picker(
        _ picker: PHPickerViewController,
        didFinishPicking results: [PHPickerResult]
    ) {
        picker.dismiss(animated: true)
        if results.isEmpty {
            result?(.success(PluxMediaPickerResult(paths: [], code: .success)))
            result = nil
            return
        }

        let group = DispatchGroup()
        var processedPaths: [String] = []
        var firstError: (code: PluxMediaPickerResultCode, message: String)? = nil

        for result in results {
            group.enter()
            processPHPickerResult(result) { path, error in
                defer { group.leave() }
                if let path = path {
                    processedPaths.append(path)
                } else if let error = error, firstError == nil {
                    firstError = error
                }
            }
        }

        group.notify(queue: .main) { [weak self] in
            guard let self = self else { return }

            let finalResult: PluxMediaPickerResult
            if let error = firstError {
                finalResult = PluxMediaPickerResult(
                    paths: [],
                    code: error.code,
                    errorMessage: error.message
                )
            } else {
                finalResult = PluxMediaPickerResult(
                    paths: processedPaths,
                    code: .success
                )
            }
            self.result?(.success(finalResult))
        }
    }

    private func processPHPickerResult(
        _ result: PHPickerResult,
        completion: @escaping (_ path: String?, _ error: (code: PluxMediaPickerResultCode, message: String)?) -> Void
    ) {
        let itemProvider = result.itemProvider

        if itemProvider.hasItemConformingToTypeIdentifier(UTType.image.identifier) {
            processPHResultImage(result: result, completion: completion)
        } else {
            processPHResultVideo(result: result, completion: completion)
        }
    }

    private func processPHResultImage(
        result: PHPickerResult,
        completion: @escaping (_ path: String?, _ error: (code: PluxMediaPickerResultCode, message: String)?) -> Void
    ) {
        result.itemProvider.loadDataRepresentation(forTypeIdentifier: UTType.image.identifier) { [weak self] data, error in
            guard let self else {
                completion(nil, (.loadFileFailed, "self is nil"))
                return
            }

            if let error = error {
                completion(nil, (.loadFileFailed, error.localizedDescription))
                return
            }

            guard let imageData = data,
                  let image = UIImage(data: imageData)
            else {
                completion(nil, (.invalidImageData, "Couldn't create image from data"))
                return
            }

            Utils.saveImageToTempFolder(
                image: image,
                compressionQuality: self.compressionQuality,
                completion: completion
            )
        }
    }

    private func processPHResultVideo(
        result: PHPickerResult,
        completion: @escaping (_ path: String?, _ error: (code: PluxMediaPickerResultCode, message: String)?) -> Void
    ) {
        result.itemProvider.loadFileRepresentation(forTypeIdentifier: UTType.item.identifier) { url, error in
            if let error = error {
                completion(nil, (.loadFileFailed, error.localizedDescription))
                return
            }

            guard let sourceUrl = url else {
                completion(nil, (.invalidFile, "Couldn't get the file URL"))
                return
            }

            Utils.saveFileToTempFolder(url: sourceUrl, completion: completion)
        }
    }
}
