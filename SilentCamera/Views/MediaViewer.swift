import AVKit
import Photos
import PhotosUI
import SwiftUI

/// Full-screen viewer for recent captures (opened from the thumbnail), with Live Photo
/// playback, video playback, favourite and delete — like Camera's photo viewer.
struct MediaViewer: View {
    let focusAssetID: String?
    let dismiss: () -> Void

    @State private var assets: [PHAsset] = []
    @State private var selection: String?
    @State private var loaded = false
    @State private var confirmDelete = false

    var body: some View {
        NavigationStack {
            ZStack {
                Color.black.ignoresSafeArea()
                if assets.isEmpty {
                    if loaded {
                        ContentUnavailableView(String(localized: "No Photos"), systemImage: "photo.on.rectangle",
                                               description: Text(String(localized: "Photos and videos you take appear here.")))
                    } else {
                        ProgressView()
                    }
                } else {
                    TabView(selection: $selection) {
                        ForEach(assets, id: \.localIdentifier) { asset in
                            AssetPage(asset: asset)
                                .tag(Optional(asset.localIdentifier))
                        }
                    }
                    .tabViewStyle(.page(indexDisplayMode: .never))
                    .ignoresSafeArea()
                }
            }
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(action: dismiss) { Image(systemName: "chevron.left") }
                        .accessibilityLabel(String(localized: "Back to Camera"))
                }
                ToolbarItem(placement: .principal) {
                    if let asset = current, let date = asset.creationDate {
                        VStack(spacing: 0) {
                            Text(date, format: .dateTime.month().day().year()).font(.system(size: 15, weight: .semibold))
                            Text(date, format: .dateTime.hour().minute()).font(.system(size: 12)).foregroundStyle(.secondary)
                        }
                    }
                }
                ToolbarItemGroup(placement: .bottomBar) {
                    if let asset = current {
                        Button {
                            MediaLibrary.toggleFavorite(asset) { _ in reload() }
                        } label: {
                            Image(systemName: asset.isFavorite ? "heart.fill" : "heart")
                        }
                        Spacer()
                        Button {
                            if let url = URL(string: "photos-redirect://") { UIApplication.shared.open(url) }
                        } label: {
                            Image(systemName: "photo.on.rectangle.angled")
                        }
                        .accessibilityLabel(String(localized: "Open Photos"))
                        Spacer()
                        Button(role: .destructive) {
                            MediaLibrary.delete(asset) { ok in if ok { reload() } }
                        } label: {
                            Image(systemName: "trash")
                        }
                    }
                }
            }
            .toolbarBackground(.hidden, for: .navigationBar)
        }
        .preferredColorScheme(.dark)
        .onAppear(perform: reload)
    }

    private var current: PHAsset? {
        assets.first { $0.localIdentifier == selection } ?? assets.first
    }

    private func reload() {
        DispatchQueue.global(qos: .userInitiated).async {
            let result = MediaLibrary.recentAssets(limit: 200)
            var list: [PHAsset] = []
            result.enumerateObjects { a, _, _ in list.append(a) }
            DispatchQueue.main.async {
                assets = list
                if selection == nil || !list.contains(where: { $0.localIdentifier == selection }) {
                    selection = focusAssetID.flatMap { id in list.first { $0.localIdentifier == id }?.localIdentifier }
                        ?? list.first?.localIdentifier
                }
                loaded = true
            }
        }
    }
}

private struct AssetPage: View {
    let asset: PHAsset
    @State private var image: UIImage?
    @State private var livePhoto: PHLivePhoto?
    @State private var player: AVPlayer?
    @State private var zoom: CGFloat = 1

    var body: some View {
        ZStack {
            if asset.mediaType == .video {
                if let player {
                    VideoPlayer(player: player)
                        .onDisappear { player.pause() }
                } else if let image {
                    Image(uiImage: image).resizable().scaledToFit()
                }
            } else if let livePhoto {
                LivePhotoView(livePhoto: livePhoto)
                    .scaleEffect(zoom)
            } else if let image {
                Image(uiImage: image).resizable().scaledToFit()
                    .scaleEffect(zoom)
            } else {
                ProgressView()
            }
        }
        .gesture(MagnifyGesture().onChanged { zoom = max(1, $0.magnification) }.onEnded { _ in
            withAnimation(.spring) { zoom = 1 }
        })
        .task(id: asset.localIdentifier) { load() }
    }

    private func load() {
        let manager = PHImageManager.default()
        let scale = UIScreen.main.scale
        let size = CGSize(width: UIScreen.main.bounds.width * scale, height: UIScreen.main.bounds.height * scale)
        let options = PHImageRequestOptions()
        options.deliveryMode = .opportunistic
        options.isNetworkAccessAllowed = true
        manager.requestImage(for: asset, targetSize: size, contentMode: .aspectFit, options: options) { img, _ in
            if let img { image = img }
        }
        if asset.mediaSubtypes.contains(.photoLive) {
            let o = PHLivePhotoRequestOptions()
            o.isNetworkAccessAllowed = true
            o.deliveryMode = .highQualityFormat
            manager.requestLivePhoto(for: asset, targetSize: size, contentMode: .aspectFit, options: o) { lp, _ in
                if let lp { livePhoto = lp }
            }
        }
        if asset.mediaType == .video {
            let o = PHVideoRequestOptions()
            o.isNetworkAccessAllowed = true
            manager.requestPlayerItem(forVideo: asset, options: o) { item, _ in
                guard let item else { return }
                DispatchQueue.main.async { player = AVPlayer(playerItem: item) }
            }
        }
    }
}

/// PHLivePhotoView wrapper: press and hold to play, like Photos.
private struct LivePhotoView: UIViewRepresentable {
    let livePhoto: PHLivePhoto

    func makeUIView(context: Context) -> PHLivePhotoView {
        let v = PHLivePhotoView()
        v.contentMode = .scaleAspectFit
        return v
    }

    func updateUIView(_ view: PHLivePhotoView, context: Context) {
        if view.livePhoto != livePhoto {
            view.livePhoto = livePhoto
            view.startPlayback(with: .hint)
        }
    }
}
