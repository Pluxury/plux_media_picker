import AVFoundation
import Foundation
import UIKit
import UniformTypeIdentifiers

enum Utils {
    /// Everything the plugin writes lives here, so clearing the cache never touches files that
    /// belong to the host app or to another plugin.
    private static let cacheDirectoryName = "plux_media_picker"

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

    static func cacheDirectory() throws -> URL {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent(cacheDirectoryName, isDirectory: true)

        if !FileManager.default.fileExists(atPath: directory.path) {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        }

        return directory
    }

    static func clearCache() -> Bool {
        do {
            let directory = try cacheDirectory()
            try FileManager.default.removeItem(at: directory)
            return true
        } catch CocoaError.fileNoSuchFile {
            return true
        } catch {
            debugPrint("Failed to clear the cache: \(error.localizedDescription)")
            return false
        }
    }

    /// Each file gets its own directory, so two pictures named `IMG_0001.JPG` can coexist
    /// without one overwriting the other while both keep a readable name.
    private static func destinationURL(for name: String) throws -> URL {
        let directory = try cacheDirectory().appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        return directory.appendingPathComponent(name.isEmpty ? UUID().uuidString : name)
    }

    /// Takes ownership of a file handed over by the system.
    ///
    /// Item providers delete their copy as soon as the completion handler returns, so the file
    /// has to be taken now. A move avoids a second copy; copying is only the fallback when the
    /// two locations are not on the same volume.
    static func adoptFile(at source: URL, preferredName: String?) throws -> URL {
        let name = preferredName?.isEmpty == false ? preferredName! : source.lastPathComponent
        let destination = try destinationURL(for: name)

        do {
            try FileManager.default.moveItem(at: source, to: destination)
        } catch {
            try FileManager.default.copyItem(at: source, to: destination)
        }

        return destination
    }

    static func write(data: Data, preferredName: String) throws -> URL {
        let destination = try destinationURL(for: preferredName)
        try data.write(to: destination)
        return destination
    }

    /// Re-encodes an image as JPEG. Returns nil when the file is not a decodable image, in which
    /// case the caller keeps the original instead of failing the whole pick.
    static func compressImage(at source: URL, quality: Double) -> URL? {
        guard let data = try? Data(contentsOf: source),
              let image = UIImage(data: data),
              let compressed = image.jpegData(compressionQuality: quality)
        else {
            return nil
        }

        let name = source.deletingPathExtension().lastPathComponent
        guard let destination = try? write(data: compressed, preferredName: "\(name).jpg") else {
            return nil
        }

        // The original was only an intermediate step towards the compressed file.
        try? FileManager.default.removeItem(at: source.deletingLastPathComponent())
        return destination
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

    static func getSizeFromUrl(_ url: URL) -> Int64 {
        // A document picked without copying is security scoped, so the size cannot be read
        // until access is granted - and access has to stay open until the read is done.
        let accessGranted = url.startAccessingSecurityScopedResource()
        defer {
            if accessGranted {
                url.stopAccessingSecurityScopedResource()
            }
        }

        do {
            let resourceValues = try url.resourceValues(forKeys: [.fileSizeKey])
            if let size = resourceValues.fileSize {
                return Int64(size)
            }

            let attributes = try FileManager.default.attributesOfItem(atPath: url.path)
            if let size = attributes[.size] as? NSNumber {
                return size.int64Value
            }
        } catch {
            debugPrint("Failed to get file size for \(url): \(error.localizedDescription)")
        }

        return 0
    }
}