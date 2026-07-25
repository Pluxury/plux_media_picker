import AVFoundation
import Foundation
import UIKit
import UniformTypeIdentifiers

enum Utils {
    static func resolveCustomContentTypes(_ allowedExtensions: [String]) -> [UTType] {
        allowedExtensions.compactMap { ext in
            let sanitized = ext.hasPrefix(".") ? String(ext.dropFirst()) : ext
            return UTType(filenameExtension: sanitized)
        }
    }

    static func topViewController() -> UIViewController? {
        let windowScene = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first

        let window = windowScene?.windows.first { $0.isKeyWindow }
        var topViewController = window?.rootViewController

        while topViewController?.presentedViewController != nil {
            topViewController = topViewController?.presentedViewController
        }

        return topViewController
    }

    static func saveFileToTempFolder(
        url: URL,
        completion: @escaping (_ path: String?, _ error: (code: PluxMediaPickerResultCode, message: String)?) -> Void
    ) {
        let destinationURL = FileManager.default.temporaryDirectory
            .appendingPathComponent(url.lastPathComponent)

        do {
            if FileManager.default.fileExists(atPath: destinationURL.path) {
                try FileManager.default.removeItem(at: destinationURL)
            }
            try FileManager.default.copyItem(at: url, to: destinationURL)
            completion(destinationURL.path, nil)
        } catch {
            completion(nil, (.saveFailed, error.localizedDescription))
        }
    }

    static func saveImageToTempFolder(
        image: UIImage,
        compressionQuality: Double,
        completion: @escaping (_ path: String?, _ error: (code: PluxMediaPickerResultCode, message: String)?) -> Void
    ) {
        guard let compressedData = image.jpegData(compressionQuality: compressionQuality) else {
            completion(nil, (.compressionFailed, "Image compression error"))
            return
        }

        let tempURL = makeTemporaryFileURL(extension: "jpg")
        do {
            try compressedData.write(to: tempURL)
            completion(tempURL.path, nil)
        } catch {
            completion(nil, (.saveFailed, error.localizedDescription))
        }
    }

    static func checkCameraPermission(completion: @escaping (Bool) -> Void) {
        let status = AVCaptureDevice.authorizationStatus(for: .video)
        switch status {
        case .authorized:
            completion(true)
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { granted in
                DispatchQueue.main.async {
                    completion(granted)
                }
            }
        case .denied, .restricted:
            completion(false)
        @unknown default:
            completion(false)
        }
    }

    static func makeTemporaryFileURL(extension ext: String) -> URL {
        return FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString)
            .appendingPathExtension(ext)
    }

    static func getMediaTypes(_ mediaType: CameraMediaType) -> [String] {
        switch mediaType {
        case .any:
            return [
                UTType.movie.identifier,
                UTType.image.identifier
            ]
        case .image:
            return [UTType.image.identifier]
        case .video:
            return [UTType.movie.identifier]
        }
    }
}
