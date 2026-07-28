import PhotosUI

/// A picked item that could not be prepared for Flutter.
typealias PickerFailure = (code: PluxMediaPickerResultCode, message: String)

class GalleryPicker {
    private var result: ((Result<PluxMediaPickerResult, Error>) -> Void)?
    private var compressionQuality: Double = 0.8

    /// Item providers call back on arbitrary queues, so the collected results need one owner.
    private let sync = DispatchQueue(label: "plux_media_picker.gallery")

    func pickMedia(maxLimit: Int64, quality: Double, completion: @escaping (Result<PluxMediaPickerResult, Error>) -> Void) {
        guard result == nil else {
            // A pigeon callback must run exactly once, so the pending call is left alone.
            completion(
                .success(
                    PluxMediaPickerResult(
                        pluxFiles: [],
                        code: .loadFileFailed,
                        errorMessage: "Another pickGallery call is already in progress"
                    )
                )
            )
            return
        }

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

    private func complete(_ pickerResult: PluxMediaPickerResult) {
        result?(.success(pickerResult))
        result = nil
    }
}

extension GalleryPicker: PHPickerViewControllerDelegate {
    func picker(
        _ picker: PHPickerViewController,
        didFinishPicking results: [PHPickerResult]
    ) {
        picker.dismiss(animated: true)

        if results.isEmpty {
            complete(PluxMediaPickerResult(pluxFiles: [], code: .success))
            return
        }

        let group = DispatchGroup()
        // Keyed by index so the reported order matches the order of selection.
        var prepared: [Int: URL] = [:]
        var failure: PickerFailure?

        for (index, item) in results.enumerated() {
            group.enter()
            prepare(item) { [sync] url, error in
                sync.async {
                    if let url = url {
                        prepared[index] = url
                    } else if let error = error, failure == nil {
                        failure = error
                    }
                    group.leave()
                }
            }
        }

        group.notify(queue: .main) { [weak self] in
            guard let self = self else { return }

            let (urls, error) = self.sync.sync {
                (prepared.sorted { $0.key < $1.key }.map { $0.value }, failure)
            }

            if let error = error {
                self.complete(
                    PluxMediaPickerResult(pluxFiles: [], code: error.code, errorMessage: error.message)
                )
                return
            }

            let pluxFiles = urls.map { url in
                PluxFile(
                    uri: url.absoluteString,
                    path: url.path,
                    name: url.lastPathComponent,
                    size: Utils.getSizeFromUrl(url)
                )
            }
            self.complete(PluxMediaPickerResult(pluxFiles: pluxFiles, code: .success))
        }
    }

    /// Moves a picked item into the plugin's cache and compresses it when asked.
    ///
    /// The photo library hands over a throwaway file that is deleted as soon as this closure
    /// returns, so taking it here is the one copy that cannot be avoided. Videos are moved as
    /// they are - they are never re-encoded.
    private func prepare(
        _ result: PHPickerResult,
        completion: @escaping (_ url: URL?, _ error: PickerFailure?) -> Void
    ) {
        let itemProvider = result.itemProvider
        let isImage = itemProvider.hasItemConformingToTypeIdentifier(UTType.image.identifier)
        let quality = compressionQuality

        itemProvider.loadFileRepresentation(forTypeIdentifier: UTType.item.identifier) { url, error in
            if let error = error {
                completion(nil, (.loadFileFailed, error.localizedDescription))
                return
            }

            guard let sourceUrl = url else {
                completion(nil, (.invalidFile, "Couldn't get the file URL"))
                return
            }

            do {
                let adopted = try Utils.adoptFile(at: sourceUrl, preferredName: nil)
                guard isImage, quality < 1.0 else {
                    completion(adopted, nil)
                    return
                }

                // Falling back to the original beats failing the pick over compression.
                completion(Utils.compressImage(at: adopted, quality: quality) ?? adopted, nil)
            } catch {
                completion(nil, (.saveFailed, error.localizedDescription))
            }
        }
    }
}