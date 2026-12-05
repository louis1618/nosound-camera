import Foundation
import LockedCameraCapture
import Photos

/// Moves photos and videos taken with the Lock Screen camera (written by the capture
/// extension into its session content directories) into the photo library.
enum LockedCaptureImporter {
    private static var running = false

    static func importPending(completion: @escaping (Int) -> Void = { _ in }) {
        #if !LOCKED_CAPTURE
        guard !running else { return }
        running = true
        Task.detached(priority: .utility) {
            var imported = 0
            for directory in LockedCameraCaptureManager.shared.sessionContentURLs {
                imported += await importDirectory(directory)
                try? await LockedCameraCaptureManager.shared.invalidateSessionContent(at: directory)
            }
            await MainActor.run {
                running = false
                completion(imported)
            }
        }
        #endif
    }

    private static func importDirectory(_ directory: URL) async -> Int {
        let fm = FileManager.default
        guard let files = try? fm.contentsOfDirectory(at: directory, includingPropertiesForKeys: [.creationDateKey]) else { return 0 }
        let photoExtensions: Set<String> = ["heic", "jpg", "jpeg", "dng"]
        let photos = files.filter { photoExtensions.contains($0.pathExtension.lowercased()) }
        let movies = files.filter { $0.pathExtension.lowercased() == "mov" }
        var used = Set<URL>()
        var count = 0
        for photo in photos {
            let stem = photo.deletingPathExtension().lastPathComponent
            let paired = movies.first { $0.deletingPathExtension().lastPathComponent == stem }
            if let paired { used.insert(paired) }
            if await save(.init(photo: photo, pairedVideo: paired, creationDate: creationDate(photo))) { count += 1 }
        }
        for movie in movies where !used.contains(movie) {
            if await save(.init(video: movie, creationDate: creationDate(movie))) { count += 1 }
        }
        return count
    }

    private static func creationDate(_ url: URL) -> Date {
        (try? url.resourceValues(forKeys: [.creationDateKey]).creationDate) ?? Date()
    }

    private static func save(_ request: MediaLibrary.SaveRequest) async -> Bool {
        await withCheckedContinuation { continuation in
            MediaLibrary.save(request) { result in
                if case .success = result { continuation.resume(returning: true) } else { continuation.resume(returning: false) }
            }
        }
    }
}
