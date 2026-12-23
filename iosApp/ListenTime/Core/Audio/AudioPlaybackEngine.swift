import AVFoundation
import Combine
import Foundation
import MediaPlayer
import ListenTimeCore

enum PlaybackContentKind: Equatable {
    case audiobook
    case music
}

struct NowPlayingSummary: Equatable {
    let key: String
    let title: String
    let subtitle: String
    let coverUrl: String?
    let kind: PlaybackContentKind
    let platformBadge: String?
}

/// Native iOS audio playback engine coordinating AVPlayer, AVAudioSession, lock-screen Now Playing
/// controls, audiobook playback (with intro/outro skip & KMP UsageLedger metering), and
/// MusicFree plugin music streaming (with custom HTTP headers, quality fallback, and synced LRC lyrics).
@MainActor
final class AudioPlaybackEngine: ObservableObject {
    private let core: ListenTimeCoreContainer
    private let store: LocalPlaybackStore
    private let musicCatalog: MusicCatalogService
    private let libraryStore: UserLibraryStore
    private let settings: AppSettingsStore

    private let player = AVPlayer()
    private var timeObserver: Any?
    private var itemEndObserver: NSObjectProtocol?
    private var interruptionObserver: NSObjectProtocol?
    private var routeChangeObserver: NSObjectProtocol?
    private var statusObservation: NSKeyValueObservation?
    private var timeControlObservation: NSKeyValueObservation?

    private var openTask: Task<Void, Never>?
    private var lyricTask: Task<Void, Never>?
    private var meterTask: Task<Void, Never>?
    private var sleepTask: Task<Void, Never>?
    private var currentAuthorization: PlaybackAuthorization?
    private var currentMusicSource: ResolvedMediaSource?
    private var currentSkip = SavedAlbumSkip(introSeconds: 0, outroSeconds: 0)
    private var lastSavedAt: TimeInterval = 0

    @Published private(set) var activeKind: PlaybackContentKind = .audiobook
    @Published private(set) var queue: [Track] = []
    @Published private(set) var currentIndex: Int = -1
    @Published private(set) var currentTrack: Track?

    @Published private(set) var musicQueue: [MusicItem] = []
    @Published private(set) var musicIndex: Int = -1
    @Published private(set) var currentSong: MusicItem?
    @Published private(set) var activeResolverPlatform: String?
    @Published private(set) var musicQuality: String = "standard"
    @Published private(set) var currentLyrics: [LyricLine] = []
    @Published private(set) var isLoadingLyrics: Bool = false

    @Published private(set) var isResolving: Bool = false
    @Published private(set) var isPlaying: Bool = false
    @Published private(set) var isBuffering: Bool = false
    @Published private(set) var positionSeconds: Double = 0
    @Published private(set) var durationSeconds: Double = 0
    @Published private(set) var playbackRate: Float = 1.0
    @Published private(set) var sleepTimerRemainingMinutes: Int?
    @Published private(set) var errorMessage: String?

    var nowPlaying: NowPlayingSummary? {
        switch activeKind {
        case .audiobook:
            guard let track = currentTrack else { return nil }
            return NowPlayingSummary(
                key: track.key,
                title: track.title,
                subtitle: track.albumTitle.isEmpty ? track.artist : track.albumTitle,
                coverUrl: track.coverUrl,
                kind: .audiobook,
                platformBadge: nil
            )
        case .music:
            guard let song = currentSong else { return nil }
            let sub = [song.artist, song.album].filter { !$0.isEmpty }.joined(separator: " · ")
            return NowPlayingSummary(
                key: song.key,
                title: song.title,
                subtitle: sub,
                coverUrl: song.artwork,
                kind: .music,
                platformBadge: song.platform
            )
        }
    }

    var hasPrevious: Bool {
        switch activeKind {
        case .audiobook: return currentIndex > 0
        case .music: return musicIndex > 0
        }
    }

    var hasNext: Bool {
        switch activeKind {
        case .audiobook: return currentIndex >= 0 && currentIndex + 1 < queue.count
        case .music: return musicIndex >= 0 && musicIndex + 1 < musicQueue.count
        }
    }

    init(
        core: ListenTimeCoreContainer,
        store: LocalPlaybackStore,
        musicCatalog: MusicCatalogService,
        libraryStore: UserLibraryStore,
        settings: AppSettingsStore
    ) {
        self.core = core
        self.store = store
        self.musicCatalog = musicCatalog
        self.libraryStore = libraryStore
        self.settings = settings
        self.playbackRate = settings.defaultAudiobookSpeed
        self.musicQuality = settings.defaultMusicQuality
        configureAudioSession(for: .audiobook)
        configureRemoteCommands()
        observePlayerEvents()
    }

    // MARK: - Public Playback APIs

    func play(tracks: [Track], startAt index: Int, skip: SavedAlbumSkip? = nil) {
        guard tracks.indices.contains(index) else { return }
        let target = tracks[index]
        // Anti-replay: tapping the already-loaded episode keeps current position & resumes if paused.
        if activeKind == .audiobook, currentTrack?.id == target.id, errorMessage == nil, currentAuthorization != nil {
            queue = tracks
            currentIndex = index
            if !isPlaying { resume() }
            return
        }
        activeKind = .audiobook
        currentSong = nil
        activeResolverPlatform = nil
        currentMusicSource = nil
        currentLyrics = []
        lyricTask?.cancel()
        lyricTask = nil
        queue = tracks
        currentIndex = index
        currentSkip = skip ?? SavedAlbumSkip(
            introSeconds: settings.defaultIntroSkipSeconds,
            outroSeconds: settings.defaultOutroSkipSeconds
        )
        loadCurrentTrack()
    }

    func playMusic(songs: [MusicItem], startAt index: Int, quality: String? = nil) {
        guard songs.indices.contains(index) else { return }
        let target = songs[index]
        let desiredQuality = quality ?? settings.defaultMusicQuality
        // Anti-replay: tapping the already-loaded song keeps position & resumes if paused.
        if activeKind == .music, currentSong?.key == target.key, errorMessage == nil, currentMusicSource != nil, musicQuality == desiredQuality {
            musicQueue = songs
            musicIndex = index
            if !isPlaying { resume() }
            return
        }
        musicQuality = desiredQuality
        activeKind = .music
        currentTrack = nil
        currentAuthorization = nil
        musicQueue = songs
        musicIndex = index
        loadCurrentSong()
    }

    func switchSongResolver(_ resolverPlatform: String?) {
        guard activeKind == .music, let song = currentSong else { return }
        musicCatalog.setSongResolverOverride(songKey: song.key, resolverPlatform: resolverPlatform)
        let resumeAt = positionSeconds
        loadCurrentSong(initialSeek: resumeAt)
    }

    func applyChosenLyric(_ source: LyricSource) {
        currentLyrics = parseLrc(source.rawLrc)
        isLoadingLyrics = false
    }

    func setMusicQuality(_ quality: String) {
        guard musicQuality != quality else { return }
        musicQuality = quality
        if activeKind == .music && currentSong != nil {
            let resumeAt = positionSeconds
            loadCurrentSong(initialSeek: resumeAt)
        }
    }

    func togglePlayPause() {
        guard nowPlaying != nil else { return }
        if isPlaying {
            pause()
        } else {
            resume()
        }
    }

    func pause() {
        player.pause()
        isPlaying = false
        if activeKind == .audiobook {
            let speed = Double(playbackRate)
            core.recordPlaybackMeterState(playing: false, buffering: false, speed: speed)
            saveCurrentProgress(force: true)
            Task { [core] in
                try? await core.observePlaybackMeter(playing: false, buffering: false, speed: speed)
            }
        }
        updateNowPlayingInfo()
    }

    func resume() {
        switch activeKind {
        case .audiobook:
            guard currentAuthorization != nil else {
                if currentIndex >= 0 { loadCurrentTrack() }
                return
            }
            configureAudioSession(for: .audiobook)
            activateAudioSession()
            player.playImmediately(atRate: playbackRate)
            isPlaying = true
            core.recordPlaybackMeterState(playing: true, buffering: isBuffering, speed: Double(playbackRate))
            updateNowPlayingInfo()
        case .music:
            guard currentMusicSource != nil else {
                if musicIndex >= 0 { loadCurrentSong() }
                return
            }
            configureAudioSession(for: .music)
            activateAudioSession()
            player.playImmediately(atRate: 1.0)
            isPlaying = true
            updateNowPlayingInfo()
        }
    }

    func seek(to seconds: Double) {
        let clamped = max(0, min(seconds, max(durationSeconds, seconds)))
        let target = CMTime(seconds: clamped, preferredTimescale: 600)
        positionSeconds = clamped
        player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
            Task { @MainActor in
                self?.updateNowPlayingInfo()
            }
        }
    }

    func skipBy(_ deltaSeconds: Double) {
        seek(to: positionSeconds + deltaSeconds)
    }

    func nextTrack() {
        switch activeKind {
        case .audiobook:
            guard hasNext else { return }
            currentIndex += 1
            loadCurrentTrack()
        case .music:
            guard hasNext else { return }
            musicIndex += 1
            loadCurrentSong()
        }
    }

    func previousTrack() {
        if positionSeconds > 3.0 {
            let target = activeKind == .audiobook ? Double(currentSkip.introSeconds) : 0
            seek(to: target)
            return
        }
        switch activeKind {
        case .audiobook:
            guard hasPrevious else { return }
            currentIndex -= 1
            loadCurrentTrack()
        case .music:
            guard hasPrevious else { return }
            musicIndex -= 1
            loadCurrentSong()
        }
    }

    func setRate(_ rate: Float) {
        let clamped = max(0.5, min(3.0, rate))
        playbackRate = clamped
        if activeKind == .audiobook {
            if isPlaying {
                player.rate = clamped
            }
            core.recordPlaybackMeterState(playing: isPlaying, buffering: isBuffering, speed: Double(clamped))
            updateNowPlayingInfo()
        }
    }

    func setSleepTimer(minutes: Int?) {
        sleepTask?.cancel()
        sleepTask = nil
        sleepTimerRemainingMinutes = minutes
        guard let minutes, minutes > 0 else { return }
        sleepTask = Task { [weak self] in
            var remaining = minutes
            while remaining > 0 {
                try? await Task.sleep(nanoseconds: 60_000_000_000)
                guard !Task.isCancelled else { return }
                remaining -= 1
                self?.sleepTimerRemainingMinutes = remaining > 0 ? remaining : nil
            }
            guard !Task.isCancelled else { return }
            self?.pause()
        }
    }

    func stopAll() {
        openTask?.cancel()
        lyricTask?.cancel()
        meterTask?.cancel()
        sleepTask?.cancel()
        if activeKind == .audiobook {
            saveCurrentProgress(force: true)
        }
        player.pause()
        player.replaceCurrentItem(with: nil)
        isPlaying = false
        isBuffering = false
        isResolving = false
        currentAuthorization = nil
        currentMusicSource = nil
        Task { [core] in
            try? await core.stopPlaybackMeter()
        }
    }

    // MARK: - Audiobook Loading

    private func loadCurrentTrack() {
        guard queue.indices.contains(currentIndex) else { return }
        let track = queue[currentIndex]
        openTask?.cancel()
        meterTask?.cancel()
        saveCurrentProgress(force: true)

        currentTrack = track
        currentAuthorization = nil
        isResolving = true
        isPlaying = false
        isBuffering = true
        errorMessage = nil
        positionSeconds = 0
        durationSeconds = track.durationSeconds

        openTask = Task { [weak self] in
            guard let self else { return }
            try? await self.core.stopPlaybackMeter()
            guard !Task.isCancelled else { return }

            if !track.albumId.isEmpty, let savedSkip = await self.store.skip(for: track.albumId) {
                self.currentSkip = savedSkip
            }
            let savedProgress = await self.store.progress(for: track.id)

            do {
                let auth = try await self.core.resolvePlayback(trackId: track.id)
                guard !Task.isCancelled else { return }
                guard let urlString = auth.urlString, let url = URL(string: urlString) else {
                    self.failPlayback(message: NSLocalizedString("player.resolving", comment: ""))
                    return
                }
                try await self.core.startPlaybackMeter(auth: auth, speed: Double(self.playbackRate))
                guard !Task.isCancelled else { return }

                self.currentAuthorization = auth
                self.currentTrack = auth.track
                self.durationSeconds = max(auth.track.durationSeconds, self.durationSeconds)
                self.isResolving = false

                let item = AVPlayerItem(url: url)
                self.attachItemObservers(to: item)
                self.configureAudioSession(for: .audiobook)
                self.activateAudioSession()
                self.player.replaceCurrentItem(with: item)

                let resumePos = self.computeInitialPosition(saved: savedProgress, duration: self.durationSeconds)
                if resumePos > 0 {
                    let target = CMTime(seconds: resumePos, preferredTimescale: 600)
                    await self.player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero)
                    self.positionSeconds = resumePos
                }

                self.player.playImmediately(atRate: self.playbackRate)
                self.isPlaying = true
                self.libraryStore.recordAudiobook(
                    albumId: auth.track.albumId,
                    albumTitle: auth.track.albumTitle,
                    trackId: auth.track.id,
                    trackTitle: auth.track.title,
                    artist: auth.track.artist,
                    coverUrl: auth.track.coverUrl,
                    positionSeconds: self.positionSeconds,
                    durationSeconds: self.durationSeconds
                )
                self.startMeterLoop()
                self.updateNowPlayingInfo()
            } catch is CancellationException {
                return
            } catch {
                guard !Task.isCancelled else { return }
                self.failPlayback(message: self.localizedError(error))
            }
        }
    }

    // MARK: - Music Loading

    private func loadCurrentSong(initialSeek: Double = 0) {
        guard musicQueue.indices.contains(musicIndex) else { return }
        let song = musicQueue[musicIndex]
        openTask?.cancel()
        lyricTask?.cancel()
        meterTask?.cancel()

        currentSong = song
        activeResolverPlatform = nil
        currentMusicSource = nil
        currentLyrics = []
        isLoadingLyrics = true
        isResolving = true
        isPlaying = false
        isBuffering = true
        errorMessage = nil
        positionSeconds = initialSeek
        durationSeconds = song.durationSeconds

        libraryStore.recordSong(song)

        openTask = Task { [weak self] in
            guard let self else { return }
            try? await self.core.stopPlaybackMeter()
            guard !Task.isCancelled else { return }

            let resolved = await self.resolveMusicWithFallback(song: song, preferredQuality: self.musicQuality)
            guard !Task.isCancelled else { return }

            let activeResolver = resolved?.resolverPlatform
            self.activeResolverPlatform = activeResolver

            // Fetch lyrics once active resolver is known so LX/Ceru resolvers can supply lyrics too.
            let shouldAutoComplete = self.settings.autoCompleteLyrics
            self.lyricTask = Task { [weak self] in
                guard let self else { return }
                let source = await self.musicCatalog.fetchLyric(
                    song: song,
                    activeResolverPlatform: activeResolver,
                    autoComplete: shouldAutoComplete
                )
                guard !Task.isCancelled else { return }
                self.currentLyrics = parseLrc(source?.rawLrc)
                self.isLoadingLyrics = false
            }

            guard let source = resolved?.source, let url = URL(string: source.url) else {
                self.failPlayback(message: NSLocalizedString("music.error.no_source", comment: ""))
                return
            }

            self.currentMusicSource = source
            self.isResolving = false

            let options: [String: Any]? = source.headers.isEmpty
                ? nil
                : ["AVURLAssetHTTPHeaderFieldsKey": source.headers]
            let asset = AVURLAsset(url: url, options: options)
            let item = AVPlayerItem(asset: asset)
            self.attachItemObservers(to: item)
            self.configureAudioSession(for: .music)
            self.activateAudioSession()
            self.player.replaceCurrentItem(with: item)

            if initialSeek > 0 {
                let target = CMTime(seconds: initialSeek, preferredTimescale: 600)
                await self.player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero)
                self.positionSeconds = initialSeek
            }

            self.player.playImmediately(atRate: 1.0)
            self.isPlaying = true
            self.updateNowPlayingInfo()
        }
    }

    private func resolveMusicWithFallback(song: MusicItem, preferredQuality: String) async -> (source: ResolvedMediaSource, resolverPlatform: String?)? {
        let fallbackOrder = [preferredQuality, "standard", "high", "low", "super"]
        var seen = Set<String>()
        let ordered = fallbackOrder.filter { seen.insert($0).inserted }
        return await musicCatalog.resolveMediaSource(song: song, qualities: ordered)
    }

    // MARK: - Helpers

    private func computeInitialPosition(saved: SavedTrackProgress?, duration: Double) -> Double {
        let intro = Double(currentSkip.introSeconds)
        guard let saved, saved.positionSeconds > intro else { return intro }
        if duration > 10, saved.positionSeconds >= duration - max(Double(currentSkip.outroSeconds), 5.0) {
            return intro
        }
        return saved.positionSeconds
    }

    private func startMeterLoop() {
        meterTask?.cancel()
        meterTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 5_000_000_000)
                guard let self, !Task.isCancelled, self.activeKind == .audiobook else { return }
                do {
                    try await self.core.observePlaybackMeter(
                        playing: self.isPlaying,
                        buffering: self.isBuffering,
                        speed: Double(self.playbackRate)
                    )
                } catch {
                    if !Task.isCancelled {
                        self.pause()
                        self.errorMessage = self.localizedError(error)
                    }
                    return
                }
            }
        }
    }

    private func failPlayback(message: String) {
        isResolving = false
        isPlaying = false
        isBuffering = false
        errorMessage = message
        player.pause()
    }

    private func localizedError(_ error: Error) -> String {
        let desc = error.localizedDescription
        if desc.contains("login_required") {
            return NSLocalizedString("player.error.login_required", comment: "")
        }
        if desc.contains("login_expired") {
            return NSLocalizedString("player.error.login_expired", comment: "")
        }
        if desc.contains("insufficient_quota") {
            return NSLocalizedString("player.error.insufficient_quota", comment: "")
        }
        return desc
    }

    private func configureAudioSession(for kind: PlaybackContentKind) {
        let session = AVAudioSession.sharedInstance()
        let mode: AVAudioSession.Mode = kind == .music ? .default : .spokenAudio
        try? session.setCategory(.playback, mode: mode, options: [.allowAirPlay, .allowBluetoothA2DP])
    }

    private func activateAudioSession() {
        try? AVAudioSession.sharedInstance().setActive(true)
    }

    private func configureRemoteCommands() {
        let center = MPRemoteCommandCenter.shared()
        center.playCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.resume() }
            return .success
        }
        center.pauseCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.pause() }
            return .success
        }
        center.togglePlayPauseCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.togglePlayPause() }
            return .success
        }
        center.nextTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.nextTrack() }
            return .success
        }
        center.previousTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.previousTrack() }
            return .success
        }
        center.skipForwardCommand.preferredIntervals = [15]
        center.skipForwardCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.skipBy(15) }
            return .success
        }
        center.skipBackwardCommand.preferredIntervals = [15]
        center.skipBackwardCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.skipBy(-15) }
            return .success
        }
        center.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let posEvent = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            Task { @MainActor in self?.seek(to: posEvent.positionTime) }
            return .success
        }
    }

    private func observePlayerEvents() {
        let interval = CMTime(seconds: 0.25, preferredTimescale: 600)
        timeObserver = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] time in
            Task { @MainActor in
                guard let self else { return }
                let seconds = time.seconds
                if seconds.isFinite && seconds >= 0 {
                    self.positionSeconds = seconds
                }
                if let itemDuration = self.player.currentItem?.duration.seconds, itemDuration.isFinite && itemDuration > 0 {
                    self.durationSeconds = itemDuration
                }
                if self.activeKind == .audiobook {
                    self.checkOutroSkip()
                    self.saveCurrentProgress(force: false)
                }
            }
        }

        timeControlObservation = player.observe(\.timeControlStatus, options: [.new]) { [weak self] player, _ in
            Task { @MainActor in
                guard let self else { return }
                switch player.timeControlStatus {
                case .playing:
                    self.isPlaying = true
                    self.isBuffering = false
                case .waitingToPlayAtSpecifiedRate:
                    self.isBuffering = true
                case .paused:
                    self.isPlaying = false
                    self.isBuffering = false
                @unknown default:
                    break
                }
                if self.activeKind == .audiobook {
                    self.core.recordPlaybackMeterState(
                        playing: self.isPlaying,
                        buffering: self.isBuffering,
                        speed: Double(self.playbackRate)
                    )
                }
                self.updateNowPlayingInfo()
            }
        }

        interruptionObserver = NotificationCenter.default.addObserver(
            forName: AVAudioSession.interruptionNotification,
            object: AVAudioSession.sharedInstance(),
            queue: .main
        ) { [weak self] notification in
            guard let info = notification.userInfo,
                  let typeRaw = info[AVAudioSessionInterruptionTypeKey] as? UInt,
                  let type = AVAudioSession.InterruptionType(rawValue: typeRaw) else { return }
            Task { @MainActor in
                guard let self else { return }
                switch type {
                case .began:
                    self.pause()
                case .ended:
                    let optionsRaw = info[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0
                    if AVAudioSession.InterruptionOptions(rawValue: optionsRaw).contains(.shouldResume) {
                        self.resume()
                    }
                @unknown default:
                    break
                }
            }
        }

        routeChangeObserver = NotificationCenter.default.addObserver(
            forName: AVAudioSession.routeChangeNotification,
            object: AVAudioSession.sharedInstance(),
            queue: .main
        ) { [weak self] notification in
            guard let info = notification.userInfo,
                  let reasonRaw = info[AVAudioSessionRouteChangeReasonKey] as? UInt,
                  let reason = AVAudioSession.RouteChangeReason(rawValue: reasonRaw),
                  reason == .oldDeviceUnavailable else { return }
            Task { @MainActor in
                self?.pause()
            }
        }
    }

    private func attachItemObservers(to item: AVPlayerItem) {
        if let existing = itemEndObserver {
            NotificationCenter.default.removeObserver(existing)
        }
        statusObservation?.invalidate()

        statusObservation = item.observe(\.status, options: [.new]) { [weak self] item, _ in
            Task { @MainActor in
                guard let self else { return }
                if item.status == .failed {
                    self.failPlayback(message: item.error?.localizedDescription ?? "Playback failed")
                }
            }
        }

        itemEndObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime,
            object: item,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in
                self?.handleTrackEnded()
            }
        }
    }

    private func checkOutroSkip() {
        guard isPlaying, currentSkip.outroSeconds > 0, durationSeconds > 15 else { return }
        let threshold = durationSeconds - Double(currentSkip.outroSeconds)
        if threshold > Double(currentSkip.introSeconds), positionSeconds >= threshold {
            handleTrackEnded()
        }
    }

    private func handleTrackEnded() {
        switch activeKind {
        case .audiobook:
            saveCurrentProgress(force: true)
            if hasNext {
                currentIndex += 1
                loadCurrentTrack()
            } else {
                pause()
            }
        case .music:
            if hasNext {
                musicIndex += 1
                loadCurrentSong()
            } else {
                pause()
            }
        }
    }

    private func saveCurrentProgress(force: Bool) {
        guard activeKind == .audiobook, let track = currentTrack else { return }
        let now = Date().timeIntervalSince1970
        if !force && now - lastSavedAt < 5.0 { return }
        lastSavedAt = now
        let pos = positionSeconds
        let dur = durationSeconds
        libraryStore.recordAudiobook(
            albumId: track.albumId,
            albumTitle: track.albumTitle,
            trackId: track.id,
            trackTitle: track.title,
            artist: track.artist,
            coverUrl: track.coverUrl,
            positionSeconds: pos,
            durationSeconds: dur
        )
        Task { [store] in
            await store.saveProgress(
                albumId: track.albumId,
                trackId: track.id,
                trackTitle: track.title,
                positionSeconds: pos,
                durationSeconds: dur
            )
        }
    }

    private func updateNowPlayingInfo() {
        guard let summary = nowPlaying else {
            MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
            return
        }
        let effectiveRate: Float = isPlaying ? (activeKind == .music ? 1.0 : playbackRate) : 0.0
        MPNowPlayingInfoCenter.default().nowPlayingInfo = [
            MPMediaItemPropertyTitle: summary.title,
            MPMediaItemPropertyArtist: summary.subtitle,
            MPMediaItemPropertyPlaybackDuration: durationSeconds,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: positionSeconds,
            MPNowPlayingInfoPropertyPlaybackRate: effectiveRate,
        ]
    }
}

private typealias CancellationException = CancellationError
