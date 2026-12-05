import CoreLocation
import Photos
import UIKit

/// Saves captures to the Photos library and reads back recent items for the viewer.
enum MediaLibrary {
    /// Set by the Lock Screen capture extension: captures are written here (the photo
    /// library isn't available while locked) and imported later by the app.
    static var contentDirectory: URL?
    static func authorizationStatus() -> PHAuthorizationStatus {
        PHPhotoLibrary.authorizationStatus(for: .readWrite)
    }

    static func requestAccess(_ completion: @escaping (Bool) -> Void) {
        if contentDirectory != nil { completion(false); return }
        let status = PHPhotoLibrary.authorizationStatus(for: .readWrite)
        switch status {
        case .authorized, .limited:
            completion(true)
        case .notDetermined:
            PHPhotoLibrary.requestAuthorization(for: .readWrite) { s in
                if s == .authorized || s == .limited {
                    DispatchQueue.main.async { completion(true) }
                } else {
                    PHPhotoLibrary.requestAuthorization(for: .addOnly) { add in
                        DispatchQueue.main.async { completion(add == .authorized) }
                    }
                }
            }
        default:
            let add = PHPhotoLibrary.authorizationStatus(for: .addOnly)
            completion(add == .authorized)
        }
    }

    struct SaveRequest {
        var photo: URL?
        var pairedVideo: URL?
        var video: URL?
        var location: CLLocation?
        var creationDate = Date()
    }

    static func save(_ request: SaveRequest, completion: @escaping (Result<String?, Error>) -> Void) {
        if let directory = contentDirectory {
            saveToDirectory(request, directory: directory, completion: completion)
            return
        }
        var identifier: String?
        PHPhotoLibrary.shared().performChanges({
            let creation = PHAssetCreationRequest.forAsset()
            let move = PHAssetResourceCreationOptions()
            move.shouldMoveFile = true
            if let photo = request.photo {
                creation.addResource(with: .photo, fileURL: photo, options: move)
                if let paired = request.pairedVideo {
                    let o = PHAssetResourceCreationOptions()
                    o.shouldMoveFile = true
                    creation.addResource(with: .pairedVideo, fileURL: paired, options: o)
                }
            } else if let video = request.video {
                creation.addResource(with: .video, fileURL: video, options: move)
            }
            creation.location = request.location
            creation.creationDate = request.creationDate
            identifier = creation.placeholderForCreatedAsset?.localIdentifier
        }, completionHandler: { success, error in
            DispatchQueue.main.async {
                if success {
                    completion(.success(identifier))
                } else {
                    // Clean up files Photos didn't take ownership of.
                    [request.photo, request.pairedVideo, request.video].compactMap { $0 }.forEach {
                        try? FileManager.default.removeItem(at: $0)
                    }
                    completion(.failure(error ?? CaptureError.notAuthorized))
                }
            }
        })
    }

    private static func saveToDirectory(_ request: SaveRequest, directory: URL, completion: @escaping (Result<String?, Error>) -> Void) {
        let fm = FileManager.default
        let stem = UUID().uuidString
        do {
            try fm.createDirectory(at: directory, withIntermediateDirectories: true)
            if let photo = request.photo {
                try fm.moveItem(at: photo, to: directory.appendingPathComponent(stem).appendingPathExtension(photo.pathExtension))
                if let paired = request.pairedVideo {
                    try fm.moveItem(at: paired, to: directory.appendingPathComponent(stem).appendingPathExtension("mov"))
                }
            } else if let video = request.video {
                try fm.moveItem(at: video, to: directory.appendingPathComponent(stem + "-video").appendingPathExtension("mov"))
            }
            DispatchQueue.main.async { completion(.success(nil)) }
        } catch {
            DispatchQueue.main.async { completion(.failure(error)) }
        }
    }

    static func recentAssets(limit: Int = 200) -> PHFetchResult<PHAsset> {
        let options = PHFetchOptions()
        options.sortDescriptors = [NSSortDescriptor(key: "creationDate", ascending: false)]
        options.fetchLimit = limit
        options.predicate = NSPredicate(format: "mediaType == %d || mediaType == %d",
                                        PHAssetMediaType.image.rawValue, PHAssetMediaType.video.rawValue)
        return PHAsset.fetchAssets(with: options)
    }

    static func delete(_ asset: PHAsset, completion: @escaping (Bool) -> Void) {
        PHPhotoLibrary.shared().performChanges({
            PHAssetChangeRequest.deleteAssets([asset] as NSArray)
        }, completionHandler: { ok, _ in DispatchQueue.main.async { completion(ok) } })
    }

    static func toggleFavorite(_ asset: PHAsset, completion: @escaping (Bool) -> Void) {
        PHPhotoLibrary.shared().performChanges({
            PHAssetChangeRequest(for: asset).isFavorite = !asset.isFavorite
        }, completionHandler: { ok, _ in DispatchQueue.main.async { completion(ok) } })
    }
}
