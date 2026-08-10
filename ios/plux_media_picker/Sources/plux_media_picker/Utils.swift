import AVFoundation
import Foundation
import UIKit
import UniformTypeIdentifiers

enum Utils {
    /// Everything the plugin writes lives here, so clearing the cache never touches files that
    /// belong to the host app or to another plugin.
    private static let cacheDirectoryName = "plux_media_picker"

    private static let fallbackMimeType = "application/octet-stream"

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
    /// A move keeps it to a single operation; copying is the fallback across volumes.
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

    /// Copies `source` to `destination`, replacing whatever was there, without the bytes
    /// crossing into Dart.
    static func copy(from source: URL, to destination: URL) throws {
        let directory = destination.deletingLastPathComponent()
        if !FileManager.default.fileExists(atPath: directory.path) {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        }

        if FileManager.default.fileExists(atPath: destination.path) {
            try FileManager.default.removeItem(at: destination)
        }

        try FileManager.default.copyItem(at: source, to: destination)
    }

    /// Re-encodes an image as JPEG. Returns nil when the file is not a decodable image.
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

    static func isCameraAvailable() -> Bool {
        UIImagePickerController.isSourceTypeAvailable(.camera)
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

    static func getMediaTypes(_ mediaType: PluxMediaType) -> [String] {
        switch mediaType {
        case .image:
            return [UTType.image.identifier]
        case .video:
            return [UTType.movie.identifier]
        case .file:
            // The camera cannot record "a file"; the caller is rejected before it gets here.
            return [UTType.image.identifier]
        }
    }

    static func mimeType(of url: URL) -> String {
        UTType(filenameExtension: url.pathExtension)?.preferredMIMEType ?? fallbackMimeType
    }

    static func mediaType(of mimeType: String) -> PluxMediaType {
        if mimeType.hasPrefix("image/") { return .image }
        if mimeType.hasPrefix("video/") { return .video }
        return .file
    }

    /// Null rather than zero: an unreadable size must not look like an empty file.
    static func getSizeFromUrl(_ url: URL) -> Int64? {
        // A document opened in place is security scoped: access is held for the whole read.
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

        return nil
    }
}
