import UIKit

class FilePicker: NSObject {
    private var result: ((Result<PluxMediaPickerResult, Error>) -> Void)?

    func pickFile(multipleSelection: Bool, allowedExtensions: [String], completion: @escaping (Result<PluxMediaPickerResult, Error>) -> Void) {
        result = completion

        var contentTypes = Utils.resolveCustomContentTypes(allowedExtensions)
        if contentTypes.isEmpty {
            contentTypes = [.item]
        }

        let picker = UIDocumentPickerViewController(forOpeningContentTypes: contentTypes, asCopy: true)

        picker.delegate = self
        picker.allowsMultipleSelection = multipleSelection

        let topViewController = Utils.topViewController()
        topViewController?.present(picker, animated: true, completion: nil)
    }
}

extension FilePicker: UIDocumentPickerDelegate {
    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        result?(.success(PluxMediaPickerResult(paths: [], code: .success)))
        result = nil
        controller.dismiss(animated: true)
    }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        let group = DispatchGroup()
        var processedPaths: [String] = []
        var firstError: (code: PluxMediaPickerResultCode, message: String)? = nil

        for sourceUrl in urls {
            group.enter()
            Utils.saveFileToTempFolder(url: sourceUrl) { path, error in
                defer {
                    group.leave()
                }

                if let path = path {
                    processedPaths.append(path)
                } else if let error = error, firstError == nil {
                    firstError = error
                }
            }
        }

        group.notify(queue: .main) { [weak self] in
            guard let self else { return }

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
}
