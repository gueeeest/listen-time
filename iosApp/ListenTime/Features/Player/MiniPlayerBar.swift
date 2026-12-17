import SwiftUI
import ListenTimeCore

struct MiniPlayerBar: View {
    @Environment(AppEnvironment.self) private var env
    let onExpand: () -> Void

    var body: some View {
        if let track = env.player.currentTrack {
            HStack(spacing: 12) {
                AsyncImage(url: track.coverUrl.flatMap(URL.init(string:))) { phase in
                    switch phase {
                    case .success(let image):
                        image.resizable().scaledToFill()
                    default:
                        RoundedRectangle(cornerRadius: 8)
                            .fill(Color.secondary.opacity(0.2))
                            .overlay { Image(systemName: "waveform").foregroundStyle(.secondary) }
                    }
                }
                .frame(width: 44, height: 44)
                .clipShape(RoundedRectangle(cornerRadius: 8))

                VStack(alignment: .leading, spacing: 2) {
                    Text(track.title)
                        .font(.subheadline.weight(.medium))
                        .lineLimit(1)
                    if let error = env.player.errorMessage {
                        Text(error)
                            .font(.caption2)
                            .foregroundStyle(.red)
                            .lineLimit(1)
                    } else if env.player.isResolving {
                        Text(NSLocalizedString("player.resolving", comment: ""))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    } else {
                        Text("\(formatSeconds(env.player.positionSeconds)) / \(formatSeconds(env.player.durationSeconds))")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                if env.player.isResolving {
                    ProgressView()
                        .frame(width: 36, height: 36)
                } else {
                    Button {
                        env.player.togglePlayPause()
                    } label: {
                        Image(systemName: env.player.isPlaying ? "pause.fill" : "play.fill")
                            .font(.title3)
                            .frame(width: 36, height: 36)
                    }
                    .buttonStyle(.plain)
                }

                Button {
                    env.player.nextTrack()
                } label: {
                    Image(systemName: "forward.end.fill")
                        .font(.body)
                        .frame(width: 32, height: 36)
                }
                .buttonStyle(.plain)
                .disabled(!env.player.hasNext)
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
