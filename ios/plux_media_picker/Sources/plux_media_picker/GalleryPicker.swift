import PhotosUI

/// A picked item that could not be prepared for Flutter.
typealias PickerFailure = (code: PluxMediaPickerResultCode, message: String)

class GalleryPicker {
    private let registry: PluxFileRegistry

    private var result: ((Result<PluxMediaPickerResult, Error>) -> Void)?
    private var compressionQuality: Double = 0.8

    /// Item providers call back on arbitrary queues, so the collected results need one owner.
    private let sync = DispatchQueue(label: "plux_media_picker.gallery")

    init(registry: PluxFileRegistry) {
        self.registry = registry
    }

    func pickMedia(
        maxLimit: Int64,
        quality: Double,
        mediaType: PluxMediaType?,
        completion: @escaping (Result<PluxMediaPickerResult, Error>) -> Void
    ) {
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
        compressionQuality = min(max(quality, 0.0), 1.0)

        var configuration = PHPickerConfiguration()
        configuration.filter = filter(for: mediaType)
        configuration.preferredAssetRepresentationMode = .current
        // Clamped the same way as on Android, where zero means one item and here means no limit.
        configuration.selectionLimit = Int(max(maxLimit, 1))

        let picker = PHPickerViewController(configuration: configuration)
        picker.delegate = self
        let topViewController = Utils.topViewController()
        topViewController?.present(picker, animated: true, completion: nil)
    }

    private func filter(for mediaType: PluxMediaType?) -> PHPickerFilter {
        switch mediaType {
        case .image:
            return .images
        case .video:
            return .videos
        default:
            return .any(of: [.images, .videos])
        }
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

            let pluxFiles = urls.map { url -> PluxFile in
                let mimeType = Utils.mimeType(of: url)
                return PluxFile(
                    uri: self.registry.register(url: url, securityScoped: false),
                    path: url.path,
                    name: url.lastPathComponent,
                    size: Utils.getSizeFromUrl(url),
                    mimeType: mimeType,
                    type: Utils.mediaType(of: mimeType),
                    source: .gallery
                )
            }
            self.complete(PluxMediaPickerResult(pluxFiles: pluxFiles, code: .success))
        }
    }

    /// Moves a picked item into the plugin's cache and compresses it when asked.
    ///
    /// The photo library hands over a throwaway file that it deletes as soon as this closure
    /// returns, so it has to be taken here. A video is moved as it is, never re-encoded.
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

                // A failed compression falls back to the original instead of failing the pick.
                completion(Utils.compressImage(at: adopted, quality: quality) ?? adopted, nil)
            } catch {
                completion(nil, (.saveFailed, error.localizedDescription))
            }
        }
    }
}
