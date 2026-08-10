import UIKit

class FilePicker: NSObject {
    private let registry: PluxFileRegistry

    private var result: ((Result<PluxMediaPickerResult, Error>) -> Void)?
    private var maxItems = 1

    init(registry: PluxFileRegistry) {
        self.registry = registry
    }

    func pickFiles(
        allowedExtensions: [String],
        maxLimit: Int64,
        completion: @escaping (Result<PluxMediaPickerResult, Error>) -> Void
    ) {
        guard result == nil else {
            // A pigeon callback must run exactly once, so the pending call is left alone.
            completion(
                .success(
                    PluxMediaPickerResult(
                        pluxFiles: [],
                        code: .loadFileFailed,
                        errorMessage: "Another pickFiles call is already in progress"
                    )
                )
            )
            return
        }

        result = completion
        maxItems = Int(max(maxLimit, 1))

        var contentTypes = Utils.resolveCustomContentTypes(allowedExtensions)
        if contentTypes.isEmpty {
            contentTypes = [.item]
        }

        // Opened in place: readFileStream and copyToFile serve the original bytes through the
        // security scoped url, so nothing lands in the app container.
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: contentTypes, asCopy: false)
        picker.allowsMultipleSelection = maxItems > 1
        picker.delegate = self

        let topViewController = Utils.topViewController()
        topViewController?.present(picker, animated: true, completion: nil)
    }

    private func complete(_ pickerResult: PluxMediaPickerResult) {
        result?(.success(pickerResult))
        result = nil
    }
}

extension FilePicker: UIDocumentPickerDelegate {
    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        complete(PluxMediaPickerResult(pluxFiles: [], code: .success))
        controller.dismiss(animated: true)
    }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        guard !urls.isEmpty else {
            complete(PluxMediaPickerResult(pluxFiles: [], code: .success))
            return
        }

        // The document chooser enforces no count of its own, so the limit is applied here.
        let pluxFiles = urls.prefix(maxItems).map { url -> PluxFile in
            let mimeType = Utils.mimeType(of: url)

            // The document stays where the user keeps it, so `path` is nil and the handle is the
            // only way in. It is taken from this url instance, while its sandbox extension lives.
            return PluxFile(
                uri: registry.register(url: url, securityScoped: true),
                path: nil,
                name: url.lastPathComponent,
                size: Utils.getSizeFromUrl(url),
                mimeType: mimeType,
                type: Utils.mediaType(of: mimeType),
                source: .files
            )
        }

        complete(PluxMediaPickerResult(pluxFiles: Array(pluxFiles), code: .success))
        controller.dismiss(animated: true)
    }
}
