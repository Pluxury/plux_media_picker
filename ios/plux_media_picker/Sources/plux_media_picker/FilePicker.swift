import UIKit

class FilePicker: NSObject {
    private var result: ((Result<PluxMediaPickerResult, Error>) -> Void)?

    func pickFile(allowedExtensions: [String], completion: @escaping (Result<PluxMediaPickerResult, Error>) -> Void) {
        guard result == nil else {
            // A pigeon callback must run exactly once, so the pending call is left alone.
            completion(
                .success(
                    PluxMediaPickerResult(
                        pluxFiles: [],
                        code: .loadFileFailed,
                        errorMessage: "Another pickFile call is already in progress"
                    )
                )
            )
            return
        }

        result = completion

        var contentTypes = Utils.resolveCustomContentTypes(allowedExtensions)
        if contentTypes.isEmpty {
            contentTypes = [.item]
        }

        // asCopy would duplicate the whole document into the app's container before the app has
        // even looked at it. Opening it in place costs nothing and readFileStream streams the
        // original bytes through the security scoped url.
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: contentTypes, asCopy: false)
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
        guard let firstURL = urls.first else {
            complete(PluxMediaPickerResult(pluxFiles: [], code: .success))
            return
        }

        // The document stays where the user keeps it. `path` is deliberately empty: reading it
        // needs a security scope that dart:io cannot enter, so the uri is the only valid handle.
        let pluxFile = PluxFile(
            uri: firstURL.absoluteString,
            path: "",
            name: firstURL.lastPathComponent,
            size: Utils.getSizeFromUrl(firstURL)
        )

        complete(PluxMediaPickerResult(pluxFiles: [pluxFile], code: .success))
        controller.dismiss(animated: true)
    }
}