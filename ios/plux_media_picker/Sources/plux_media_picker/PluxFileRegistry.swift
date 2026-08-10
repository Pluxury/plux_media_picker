import Foundation

/// Maps the `plux://` handle handed to Dart onto the url it stands for.
///
/// A url vended by `UIDocumentPickerViewController` carries a sandbox extension that belongs to that
/// url instance: turning it into a string drops the extension, so a rebuilt url cannot enter the
/// security scope. A bookmark keeps the access, which is why a document is registered as bookmark
/// data and resolved again on every read. The plugin's own files need no scope and are kept as a
/// plain path.
///
/// Entries live in `UserDefaults`, so a bookmark also survives the app being relaunched.
final class PluxFileRegistry {
    private enum Kind: String {
        case bookmark
        case file
    }

    private enum Keys {
        static let entries = "plux_media_picker.registry"
        static let kind = "kind"
        static let bookmark = "bookmark"
        static let path = "path"
    }

    private static let handlePrefix = "plux://"

    private let defaults: UserDefaults
    private let lock = NSLock()

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    /// Registers `url` and returns its handle.
    ///
    /// `securityScoped` must be true for anything that came from the document picker. The plugin's
    /// own files need no scope and are kept as a plain path, which stays valid even after the file
    /// is rewritten in place.
    func register(url: URL, securityScoped: Bool) -> String {
        lock.lock()
        defer { lock.unlock() }

        var entries = read()
        let handle = PluxFileRegistry.handlePrefix + UUID().uuidString

        if securityScoped, let bookmark = makeBookmark(for: url) {
            entries[handle] = [Keys.kind: Kind.bookmark.rawValue, Keys.bookmark: bookmark]
        } else {
            entries[handle] = [Keys.kind: Kind.file.rawValue, Keys.path: url.path]
        }

        write(entries)
        return handle
    }

    func resolve(handle: String) -> URL? {
        lock.lock()
        defer { lock.unlock() }

        guard let entry = read()[handle] else {
            debugPrint("PluxFileRegistry: unknown handle \(handle)")
            return nil
        }

        switch Kind(rawValue: entry[Keys.kind] as? String ?? "") {
        case .file:
            guard let path = entry[Keys.path] as? String else { return nil }
            return URL(fileURLWithPath: path)

        case .bookmark:
            guard let data = entry[Keys.bookmark] as? Data else { return nil }
            var isStale = false
            guard let url = try? URL(resolvingBookmarkData: data, bookmarkDataIsStale: &isStale) else {
                debugPrint("PluxFileRegistry: cannot resolve the bookmark behind \(handle)")
                return nil
            }
            return url

        case .none:
            return nil
        }
    }

    func clear() {
        lock.lock()
        defer { lock.unlock() }

        defaults.removeObject(forKey: Keys.entries)
    }

    /// Takes a bookmark with the default options.
    private func makeBookmark(for url: URL) -> Data? {
        // The scope has to be open while the bookmark is taken.
        let accessGranted = url.startAccessingSecurityScopedResource()
        defer {
            if accessGranted {
                url.stopAccessingSecurityScopedResource()
            }
        }

        do {
            return try url.bookmarkData()
        } catch {
            debugPrint("PluxFileRegistry: cannot bookmark \(url): \(error.localizedDescription)")
            return nil
        }
    }

    private func read() -> [String: [String: Any]] {
        defaults.dictionary(forKey: Keys.entries) as? [String: [String: Any]] ?? [:]
    }

    private func write(_ entries: [String: [String: Any]]) {
        defaults.set(entries, forKey: Keys.entries)
    }
}
