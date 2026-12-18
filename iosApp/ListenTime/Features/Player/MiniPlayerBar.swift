import SwiftUI
import ListenTimeCore

struct MiniPlayerBar: View {
    @EnvironmentObject private var player: AudioPlaybackEngine
    let onExpand: () -> Void

    var body: some View {
        if let item = player.nowPlaying {
            HStack(spacing: 12) {
                AsyncImage(url: item.coverUrl.flatMap(URL.init(string:))) { phase in
                    switch phase {
                    case .success(let image):
                        image.resizable().scaledToFill()
                    default:
                        RoundedRectangle(cornerRadius: 8)
                            .fill(Color.secondary.opacity(0.2))
                            .overlay {
                                Image(systemName: item.kind == .music ? "music.note" : "waveform")
                                    .foregroundStyle(.secondary)
                            }
                    }
                }
                .frame(width: 44, height: 44)
                .clipShape(RoundedRectangle(cornerRadius: 8))

                VStack(alignment: .leading, spacing: 2) {
                    Text(item.title)
                        .font(.subheadline.weight(.medium))
                        .lineLimit(1)
                    if let error = player.errorMessage {
                        Text(error)
                            .font(.caption2)
                            .foregroundStyle(.red)
                            .lineLimit(1)
                    } else if player.isResolving {
                        Text(NSLocalizedString("player.resolving", comment: ""))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    } else if item.kind == .music && !item.subtitle.isEmpty {
                        Text(item.subtitle)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    } else {
                        Text("\(formatSeconds(player.positionSeconds)) / \(formatSeconds(player.durationSeconds))")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                if player.isResolving {
                    ProgressView()
                        .frame(width: 36, height: 36)
                } else {
                    Button {
                        player.togglePlayPause()
                    } label: {
                        Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
                            .font(.title3)
                            .frame(width: 36, height: 36)
                    }
                    .buttonStyle(.plain)
                }

                Button {
                    player.nextTrack()
                } label: {
                    Image(systemName: "forward.end.fill")
                        .font(.body)
                        .frame(width: 32, height: 36)
                }
                .buttonStyle(.plain)
                .disabled(!player.hasNext)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .shadow(color: .black.opacity(0.12), radius: 8, y: 2)
            .contentShape(Rectangle())
            .onTapGesture(perform: onExpand)
        }
    }
}
