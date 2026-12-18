import SwiftUI
import ListenTimeCore

func formatCompactCount(_ count: Int64) -> String {
    if count >= 100_000_000 {
        let value = Double(count) / 100_000_000.0
        return String(format: NSLocalizedString("discover.stat.yi", comment: ""), value)
    } else if count >= 10_000 {
        let value = Double(count) / 10_000.0
        return String(format: NSLocalizedString("discover.stat.wan", comment: ""), value)
    } else {
        return "\(count)"
    }
}

struct AlbumCoverView: View {
    let urlString: String?
    var cornerRadius: CGFloat = 12

    var body: some View {
        AsyncImage(url: urlString.flatMap(URL.init(string:))) { phase in
            switch phase {
            case .success(let image):
                image.resizable().scaledToFill()
            default:
                RoundedRectangle(cornerRadius: cornerRadius)
                    .fill(Color.secondary.opacity(0.15))
                    .overlay {
                        Image(systemName: "book.closed")
                            .foregroundStyle(.secondary)
                    }
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius))
    }
}

struct PlayCountPill: View {
    let count: Int64

    var body: some View {
        HStack(spacing: 3) {
            Image(systemName: "headphones")
                .font(.system(size: 9, weight: .semibold))
            Text(formatCompactCount(count))
                .font(.system(size: 10, weight: .semibold))
        }
        .foregroundColor(.white)
        .padding(.horizontal, 6)
        .padding(.vertical, 2)
        .background(Color.black.opacity(0.58))
        .clipShape(Capsule())
    }
}

struct AlbumCardView: View {
    let album: Album
    var stats: AlbumStats? = nil
    var width: CGFloat = 116
    var singleLineTitle: Bool = false

    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            ZStack(alignment: .bottomTrailing) {
                AlbumCoverView(urlString: album.coverUrl, cornerRadius: 12)
                    .frame(width: width, height: width)

                if let playCount = stats?.playCount?.int64Value, playCount > 0 {
                    PlayCountPill(count: playCount)
                        .padding(5)
                }
            }

            Text(album.title)
                .font(.footnote.weight(.medium))
                .foregroundColor(.primary)
                .lineLimit(singleLineTitle ? 1 : 2)
                .multilineTextAlignment(.leading)
                .frame(width: width, alignment: .leading)

            if !album.artist.isEmpty {
                Text(album.artist)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .frame(width: width, alignment: .leading)
            }
        }
    }
}

struct AlbumGridCardView: View {
    let album: Album
    var stats: AlbumStats? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            ZStack(alignment: .bottomTrailing) {
                AlbumCoverView(urlString: album.coverUrl, cornerRadius: 12)
                    .aspectRatio(1, contentMode: .fit)

                if let playCount = stats?.playCount?.int64Value, playCount > 0 {
                    PlayCountPill(count: playCount)
                        .padding(5)
                }
            }

            Text(album.title)
                .font(.footnote.weight(.medium))
                .foregroundColor(.primary)
                .lineLimit(2)
                .multilineTextAlignment(.leading)

            if !album.artist.isEmpty {
                Text(album.artist)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct FeaturedHeroCardView: View {
    let album: Album
    var stats: AlbumStats? = nil

    var body: some View {
        ZStack(alignment: .bottomLeading) {
            AlbumCoverView(urlString: album.coverUrl, cornerRadius: 18)
                .frame(width: 248, height: 156)

            LinearGradient(
                colors: [Color.clear, Color.black.opacity(0.72)],
                startPoint: .top,
                endPoint: .bottom
            )
            .clipShape(RoundedRectangle(cornerRadius: 18))

            VStack(alignment: .leading, spacing: 4) {
                Text(album.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(.white)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)

                HStack(spacing: 8) {
                    if !album.artist.isEmpty {
                        Text(album.artist)
                            .font(.caption)
                            .foregroundColor(.white.opacity(0.85))
                            .lineLimit(1)
                    }
                    if let playCount = stats?.playCount?.int64Value, playCount > 0 {
                        Text(formatCompactCount(playCount))
                            .font(.caption2.weight(.medium))
                            .foregroundColor(.white.opacity(0.85))
                    }
                }
            }
            .padding(14)
        }
        .frame(width: 248, height: 156)
    }
}

struct RankPositionBadge: View {
    let position: Int

    private var badgeColor: Color {
        switch position {
        case 1: return Color(red: 0.90, green: 0.62, blue: 0.08)
        case 2: return Color(red: 0.56, green: 0.60, blue: 0.66)
        case 3: return Color(red: 0.74, green: 0.45, blue: 0.24)
        default: return .secondary
        }
    }

    var body: some View {
        Text("\(position)")
            .font(.system(size: position <= 3 ? 16 : 14, weight: position <= 3 ? .bold : .semibold, design: .rounded))
            .foregroundColor(badgeColor)
            .frame(width: 28, alignment: .center)
    }
}

struct RankAlbumRowView: View {
    let position: Int?
    let album: Album
    let stats: AlbumStats?

    var body: some View {
        HStack(spacing: 12) {
            if let position {
                RankPositionBadge(position: position)
            }

            AlbumCoverView(urlString: album.coverUrl, cornerRadius: 10)
                .frame(width: 54, height: 54)

            VStack(alignment: .leading, spacing: 4) {
                Text(album.title)
                    .font(.subheadline.weight(.medium))
                    .foregroundColor(.primary)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)

                HStack(spacing: 8) {
                    if !album.artist.isEmpty {
                        Text(album.artist)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    if let playCount = stats?.playCount?.int64Value, playCount > 0 {
                        Text(formatCompactCount(playCount))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    if let score = stats?.score?.doubleValue, score > 0 {
                        Text(String(format: "%.1f", score))
                            .font(.caption2.weight(.semibold))
                            .foregroundColor(.orange)
                    }
                }
            }

            Spacer(minLength: 4)
        }
        .padding(.vertical, 6)
        .contentShape(Rectangle())
    }
}

struct DiscoverErrorView: View {
    let message: String
    let onRetry: () -> Void

    var body: some View {
        VStack(spacing: 12) {
            Text(message)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 24)
            Button(NSLocalizedString("common.retry", comment: ""), action: onRetry)
                .buttonStyle(.borderedProminent)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 48)
    }
}

struct DiscoverPillChip: View {
    let title: String
    let selected: Bool
    var icon: String? = nil
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 4) {
                if let icon {
                    Image(systemName: icon)
                        .font(.caption.weight(.semibold))
                }
                Text(title)
                    .font(.subheadline.weight(selected ? .semibold : .regular))
                    .lineLimit(1)
            }
            .padding(.horizontal, 13)
            .padding(.vertical, 7)
            .background(selected ? Color.accentColor : Color.secondary.opacity(0.12))
            .foregroundColor(selected ? .white : .primary)
            .clipShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}
