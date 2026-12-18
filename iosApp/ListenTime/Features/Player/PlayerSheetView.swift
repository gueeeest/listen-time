import SwiftUI
import ListenTimeCore

struct PlayerSheetView: View {
    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var player: AudioPlaybackEngine
    @Environment(\.dismiss) private var dismiss

    @State private var isScrubbing = false
    @State private var scrubPosition: Double = 0
    @State private var showTranscript = false
    @State private var showLyrics = false
    @State private var showQueue = false
    @State private var transcriptText: String?
    @State private var loadingTranscript = false

    private let rates: [Float] = [0.75, 1.0, 1.25, 1.5, 2.0, 2.5, 3.0]
    private let timerPresets: [Int?] = [nil, 15, 30, 45, 60]
    private let qualities: [(String, String)] = [
        ("low", NSLocalizedString("music.quality.low", comment: "")),
        ("standard", NSLocalizedString("music.quality.standard", comment: "")),
        ("high", NSLocalizedString("music.quality.high", comment: "")),
        ("super", NSLocalizedString("music.quality.super", comment: "")),
    ]

    var body: some View {
        CompatNavigationStack {
            VStack(spacing: 20) {
                if let item = player.nowPlaying {
                    artwork(item)
                    titleBlock(item)
                    if let error = player.errorMessage {
                        Text(error)
                            .font(.footnote)
                            .foregroundStyle(.red)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 20)
                    }
                    progressBlock
                    transportControls(kind: item.kind)
                    if item.kind == .audiobook, let track = player.currentTrack {
                        audiobookAccessoryControls(track)
                    } else {
                        musicAccessoryControls
                    }
                } else {
                    EmptyPlaceholderView(
                        title: NSLocalizedString("common.empty", comment: ""),
                        systemImage: "headphones"
                    )
                }
            }
            .padding(24)
            .navigationTitle(NSLocalizedString("player.title", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button(NSLocalizedString("common.done", comment: "")) {
                        dismiss()
                    }
                }
            }
            .sheet(isPresented: $showTranscript) {
                TranscriptModalView(text: transcriptText, isLoading: loadingTranscript)
            }
            .sheet(isPresented: $showLyrics) {
                LyricsModalView()
                    .environmentObject(player)
            }
            .sheet(isPresented: $showQueue) {
                QueueModalView()
                    .environmentObject(player)
            }
        }
    }

    private func artwork(_ item: NowPlayingSummary) -> some View {
        AsyncImage(url: item.coverUrl.flatMap(URL.init(string:))) { phase in
            switch phase {
            case .success(let image):
                image.resizable().scaledToFill()
            default:
                RoundedRectangle(cornerRadius: 20)
                    .fill(Color.secondary.opacity(0.15))
                    .overlay {
                        Image(systemName: item.kind == .music ? "music.note" : "headphones")
                            .font(.system(size: 56))
                            .foregroundStyle(.secondary)
                    }
            }
        }
        .frame(width: 240, height: 240)
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .shadow(color: .black.opacity(0.18), radius: 14, y: 6)
    }

    private func titleBlock(_ item: NowPlayingSummary) -> some View {
        VStack(spacing: 6) {
            Text(item.title)
                .font(.title3.bold())
                .multilineTextAlignment(.center)
                .lineLimit(2)
            HStack(spacing: 6) {
                if let badge = item.platformBadge, !badge.isEmpty {
                    Text(badge)
                        .font(.caption2.weight(.semibold))
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2)
                        .background(Color.accentColor.opacity(0.16))
                        .foregroundColor(.accentColor)
                        .clipShape(Capsule())
                }
                if !item.subtitle.isEmpty {
                    Text(item.subtitle)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
        }
    }

    private var progressBlock: some View {
        let duration = max(player.durationSeconds, 1)
        let displayed = isScrubbing ? scrubPosition : player.positionSeconds
        return VStack(spacing: 6) {
            Slider(
                value: Binding(
                    get: { min(displayed, duration) },
                    set: { scrubPosition = $0 }
                ),
                in: 0...duration,
                onEditingChanged: { editing in
                    isScrubbing = editing
                    if !editing {
                        player.seek(to: scrubPosition)
                    }
                }
            )
            HStack {
                Text(formatSeconds(displayed))
                Spacer()
                Text(formatSeconds(player.durationSeconds))
            }
            .font(.caption.monospacedDigit())
            .foregroundStyle(.secondary)
        }
    }

    private func transportControls(kind: PlaybackContentKind) -> some View {
        HStack(spacing: kind == .audiobook ? 28 : 40) {
            Button { player.previousTrack() } label: {
                Image(systemName: "backward.end.fill").font(.title2)
            }
            .disabled(!player.hasPrevious && player.positionSeconds <= 3)

            if kind == .audiobook {
                Button { player.skipBy(-15) } label: {
                    Image(systemName: "gobackward.15").font(.title2)
                }
            }

            Button { player.togglePlayPause() } label: {
                if player.isResolving || player.isBuffering {
                    ProgressView()
                        .frame(width: 56, height: 56)
                } else {
                    Image(systemName: player.isPlaying ? "pause.circle.fill" : "play.circle.fill")
                        .font(.system(size: 56))
                }
            }

            if kind == .audiobook {
                Button { player.skipBy(15) } label: {
                    Image(systemName: "goforward.15").font(.title2)
                }
            }

            Button { player.nextTrack() } label: {
                Image(systemName: "forward.end.fill").font(.title2)
            }
            .disabled(!player.hasNext)
        }
        .foregroundStyle(.primary)
    }

    private func audiobookAccessoryControls(_ track: Track) -> some View {
        HStack(spacing: 16) {
            Menu {
                ForEach(rates, id: \.self) { rate in
                    Button {
                        player.setRate(rate)
                    } label: {
                        HStack {
                            Text(String(format: "%.2gx", rate))
                            if abs(player.playbackRate - rate) < 0.01 {
                                Image(systemName: "checkmark")
                            }
                        }
                    }
                }
            } label: {
                VStack(spacing: 4) {
                    Text(String(format: "%.2gx", player.playbackRate))
                        .font(.subheadline.bold())
                    Text(NSLocalizedString("player.speed", comment: ""))
                        .font(.caption2)
                }
                .frame(maxWidth: .infinity)
            }

            sleepTimerMenu

            Button {
                showTranscript = true
                Task { await loadTranscript(trackId: track.id) }
            } label: {
                VStack(spacing: 4) {
                    Image(systemName: "doc.plaintext")
                    Text(NSLocalizedString("player.transcript", comment: ""))
                        .font(.caption2)
                }
                .frame(maxWidth: .infinity)
            }

            queueButton
        }
        .buttonStyle(.plain)
        .foregroundStyle(.secondary)
        .padding(.top, 8)
    }

    private var musicAccessoryControls: some View {
        HStack(spacing: 16) {
            Menu {
                ForEach(qualities, id: \.0) { code, label in
                    Button {
                        player.setMusicQuality(code)
                    } label: {
                        HStack {
                            Text(label)
                            if player.musicQuality == code {
                                Image(systemName: "checkmark")
                            }
                        }
                    }
                }
            } label: {
                let currentLabel = qualities.first { $0.0 == player.musicQuality }?.1 ?? player.musicQuality
                VStack(spacing: 4) {
                    Text(currentLabel)
                        .font(.subheadline.bold())
                    Text(NSLocalizedString("music.quality", comment: ""))
                        .font(.caption2)
                }
                .frame(maxWidth: .infinity)
            }

            sleepTimerMenu

            Button {
                showLyrics = true
            } label: {
                VStack(spacing: 4) {
                    Image(systemName: "quote.bubble")
                    Text(NSLocalizedString("music.lyrics", comment: ""))
                        .font(.caption2)
                }
                .frame(maxWidth: .infinity)
            }

            queueButton
        }
        .buttonStyle(.plain)
        .foregroundStyle(.secondary)
        .padding(.top, 8)
    }

    private var sleepTimerMenu: some View {
        Menu {
            ForEach(timerPresets, id: \.self) { minutes in
                Button {
                    player.setSleepTimer(minutes: minutes)
                } label: {
                    if let minutes {
                        Text(String(format: NSLocalizedString("player.timer.minutes", comment: ""), minutes))
                    } else {
                        Text(NSLocalizedString("player.timer.off", comment: ""))
                    }
                }
            }
        } label: {
            VStack(spacing: 4) {
                Image(systemName: player.sleepTimerRemainingMinutes != nil ? "moon.zzz.fill" : "moon.zzz")
                if let remaining = player.sleepTimerRemainingMinutes {
                    Text(String(format: NSLocalizedString("player.timer.minutes", comment: ""), remaining))
                        .font(.caption2)
                } else {
                    Text(NSLocalizedString("player.timer", comment: ""))
                        .font(.caption2)
                }
            }
            .frame(maxWidth: .infinity)
        }
    }

    private var queueButton: some View {
        Button {
            showQueue = true
        } label: {
            VStack(spacing: 4) {
                Image(systemName: "list.bullet")
                Text(NSLocalizedString("player.queue", comment: ""))
                    .font(.caption2)
            }
            .frame(maxWidth: .infinity)
        }
    }

    private func loadTranscript(trackId: String) async {
        loadingTranscript = true
        transcriptText = try? await env.core.loadTranscript(trackId: trackId)
        loadingTranscript = false
    }
}

private struct LyricsModalView: View {
    @EnvironmentObject private var player: AudioPlaybackEngine
    @Environment(\.dismiss) private var dismiss

    private var activeIndex: Int? {
        let pos = player.positionSeconds
        var found: Int?
        for (idx, line) in player.currentLyrics.enumerated() {
            if line.timeSeconds <= pos + 0.15 {
                found = idx
            } else {
                break
            }
        }
        return found
    }

    var body: some View {
        CompatNavigationStack {
            Group {
                if player.isLoadingLyrics {
                    ProgressView(NSLocalizedString("common.loading", comment: ""))
                } else if player.currentLyrics.isEmpty {
                    EmptyPlaceholderView(
                        title: NSLocalizedString("music.lyrics", comment: ""),
                        systemImage: "quote.bubble",
                        description: NSLocalizedString("music.lyrics.empty", comment: "")
                    )
                } else {
                    ScrollViewReader { proxy in
                        ScrollView {
                            LazyVStack(alignment: .center, spacing: 14) {
                                ForEach(Array(player.currentLyrics.enumerated()), id: \.element.id) { idx, line in
                                    let isCurrent = idx == activeIndex
                                    Button {
                                        if line.timeSeconds > 0 {
                                            player.seek(to: line.timeSeconds)
                                        }
                                    } label: {
                                        Text(line.text.isEmpty ? "…" : line.text)
                                            .font(isCurrent ? .headline : .body)
                                            .foregroundColor(isCurrent ? .accentColor : .secondary)
                                            .multilineTextAlignment(.center)
                                            .frame(maxWidth: .infinity)
                                            .padding(.horizontal, 20)
                                    }
                                    .buttonStyle(.plain)
                                    .id(idx)
                                }
                            }
                            .padding(.vertical, 32)
                        }
                        .onChange(of: activeIndex) { nextIndex in
                            if let nextIndex {
                                withAnimation(.easeInOut(duration: 0.25)) {
                                    proxy.scrollTo(nextIndex, anchor: .center)
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle(NSLocalizedString("music.lyrics", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button(NSLocalizedString("common.done", comment: "")) { dismiss() }
                }
            }
        }
    }
}

private struct TranscriptModalView: View {
    @Environment(\.dismiss) private var dismiss
    let text: String?
    let isLoading: Bool

    var body: some View {
        CompatNavigationStack {
            Group {
                if isLoading {
                    ProgressView(NSLocalizedString("common.loading", comment: ""))
                } else if let text, !text.isEmpty {
                    ScrollView {
                        Text(text)
                            .font(.body)
                            .lineSpacing(6)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(20)
                    }
                } else {
                    EmptyPlaceholderView(
                        title: NSLocalizedString("player.transcript", comment: ""),
                        systemImage: "doc.plaintext",
                        description: NSLocalizedString("player.transcript.empty", comment: "")
                    )
                }
            }
            .navigationTitle(NSLocalizedString("player.transcript", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button(NSLocalizedString("common.done", comment: "")) { dismiss() }
                }
            }
        }
    }
}

private struct QueueModalView: View {
    @EnvironmentObject private var player: AudioPlaybackEngine
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        CompatNavigationStack {
            List {
                if player.activeKind == .audiobook {
                    ForEach(Array(player.queue.enumerated()), id: \.element.id) { index, track in
                        Button {
                            player.play(tracks: player.queue, startAt: index)
                            dismiss()
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(track.title)
                                        .foregroundStyle(index == player.currentIndex ? Color.accentColor : .primary)
                                        .lineLimit(2)
                                    Text(formatSeconds(track.durationSeconds))
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                if index == player.currentIndex {
                                    Image(systemName: "waveform").foregroundStyle(Color.accentColor)
                                }
                            }
                        }
                    }
                } else {
                    ForEach(Array(player.musicQueue.enumerated()), id: \.element.key) { index, song in
                        Button {
                            player.playMusic(songs: player.musicQueue, startAt: index)
                            dismiss()
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(song.title)
                                        .foregroundStyle(index == player.musicIndex ? Color.accentColor : .primary)
                                        .lineLimit(1)
                                    Text(song.artist)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                Spacer()
                                if index == player.musicIndex {
                                    Image(systemName: "waveform").foregroundStyle(Color.accentColor)
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle(NSLocalizedString("player.queue", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button(NSLocalizedString("common.done", comment: "")) { dismiss() }
                }
            }
        }
    }
}
