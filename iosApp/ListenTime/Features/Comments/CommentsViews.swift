import SwiftUI
import ListenTimeCore

private func formatCommentDate(_ millis: Int64?) -> String {
    guard let millis, millis > 0 else { return "" }
    let seconds = millis > 10_000_000_000 ? Double(millis) / 1000.0 : Double(millis)
    let date = Date(timeIntervalSince1970: seconds)
    let formatter = DateFormatter()
    formatter.dateFormat = "yyyy-MM-dd HH:mm"
    return formatter.string(from: date)
}

// MARK: - 1. Audiobook Album Reviews (专辑评价)

struct AlbumReviewsView: View {
    @EnvironmentObject private var env: AppEnvironment
    let albumId: String
    let albumTitle: String

    @State private var newest = false
    @State private var score: AlbumScore?
    @State private var reviews: [AlbumReview] = []
    @State private var page: Int32 = 0
    @State private var hasMore = false
    @State private var isLoading = false
    @State private var errorMessage: String?
    @State private var activeReplyReview: AlbumReview?

    var body: some View {
        List {
            if let score, score.albumScore != nil || !score.recommendation.isEmpty {
                Section {
                    scoreHeader(score)
                }
            }

            Section {
                Picker("", selection: $newest) {
                    Text(NSLocalizedString("comments.sort.hot", comment: "")).tag(false)
                    Text(NSLocalizedString("comments.sort.newest", comment: "")).tag(true)
                }
                .pickerStyle(.segmented)
                .onChange(of: newest) { _ in
                    Task { await loadPage(1) }
                }
            }

            if isLoading && reviews.isEmpty {
                Section {
                    HStack { Spacer(); ProgressView(NSLocalizedString("common.loading", comment: "")); Spacer() }
                        .padding(.vertical, 24)
                }
            } else if let error = errorMessage, reviews.isEmpty {
                Section {
                    DiscoverErrorView(message: error) {
                        Task { await loadPage(1) }
                    }
                }
            } else if reviews.isEmpty {
                Section {
                    Text(NSLocalizedString("comments.empty", comment: ""))
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 24)
                }
            } else {
                Section {
                    ForEach(reviews, id: \.id) { review in
                        reviewRow(review)
                    }

                    if hasMore {
                        Button {
                            Task { await loadPage(page + 1) }
                        } label: {
                            HStack {
                                Spacer()
                                if isLoading { ProgressView() } else { Text(NSLocalizedString("discover.load_more", comment: "")) }
                                Spacer()
                            }
                        }
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .safeAreaInset(edge: .bottom) { Color.clear.frame(height: 80) }
        .navigationTitle(NSLocalizedString("comments.album_reviews", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .refreshable {
            await loadPage(1)
        }
        .onAppear {
            if page == 0 && !isLoading {
                Task { await loadPage(1) }
            }
        }
        .sheet(item: Binding(
            get: { activeReplyReview.map { ReviewWrapper(review: $0) } },
            set: { activeReplyReview = $0?.review }
        )) { wrapper in
            AlbumReviewRepliesSheet(albumId: albumId, review: wrapper.review)
                .environmentObject(env)
        }
    }

    private func scoreHeader(_ score: AlbumScore) -> some View {
        HStack(spacing: 16) {
            if let value = score.albumScore?.doubleValue, value > 0 {
                VStack(spacing: 2) {
                    Text(String(format: "%.1f", value))
                        .font(.system(size: 32, weight: .bold, design: .rounded))
                        .foregroundColor(.orange)
                    if let count = score.ratingCount?.int32Value, count > 0 {
                        Text(String(format: NSLocalizedString("comments.rating_count", comment: ""), count))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
                .frame(minWidth: 72)
            }

            VStack(alignment: .leading, spacing: 4) {
                if !score.recommendation.isEmpty {
                    Text(score.recommendation)
                        .font(.subheadline.weight(.semibold))
                }
                if let total = score.commentCount?.int32Value, total > 0 {
                    Text(String(format: NSLocalizedString("comments.total_count", comment: ""), total))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            Spacer()
        }
        .padding(.vertical, 4)
    }

    private func reviewRow(_ review: AlbumReview) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                AlbumCoverView(urlString: review.avatarUrl, cornerRadius: 16)
                    .frame(width: 32, height: 32)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(review.author.isEmpty ? NSLocalizedString("comments.anonymous", comment: "") : review.author)
                            .font(.subheadline.weight(.medium))
                            .lineLimit(1)
                        if review.highQuality {
                            Text(NSLocalizedString("comments.featured_badge", comment: ""))
                                .font(.system(size: 10, weight: .semibold))
                                .padding(.horizontal, 5)
                                .padding(.vertical, 1)
                                .background(Color.orange.opacity(0.16))
                                .foregroundColor(.orange)
                                .clipShape(Capsule())
                        }
                    }
                    let dateText = formatCommentDate(review.createdAtMillis)
                    if !dateText.isEmpty {
                        Text(dateText)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer()
                if let likes = review.likes?.int64Value, likes > 0 {
                    Label(formatCompactCount(likes), systemImage: "hand.thumbsup")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
            }

            Text(review.content)
                .font(.body)
                .fixedSize(horizontal: false, vertical: true)

            if let preview = review.preview {
                VStack(alignment: .leading, spacing: 4) {
                    Text("\(preview.author): \(preview.content)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(3)
                }
                .padding(8)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.secondary.opacity(0.08))
                .clipShape(RoundedRectangle(cornerRadius: 8))
            }

            if review.replyCount > 0 {
                Button {
                    activeReplyReview = review
                } label: {
                    Text(String(format: NSLocalizedString("comments.view_replies", comment: ""), review.replyCount))
                        .font(.caption.weight(.medium))
                        .foregroundColor(.accentColor)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.vertical, 4)
    }

    private func loadPage(_ target: Int32) async {
        isLoading = true
        errorMessage = nil
        do {
            let res = try await env.core.loadAlbumReviews(albumId: albumId, page: target, newest: newest)
            if target == 1 {
                score = res.score
                reviews = res.items
            } else {
                let existing = Set(reviews.map(\.id))
                reviews.append(contentsOf: res.items.filter { !existing.contains($0.id) })
            }
            page = res.page
            hasMore = res.hasMore
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }
}

private struct ReviewWrapper: Identifiable {
    let review: AlbumReview
    var id: String { review.id }
}

private struct AlbumReviewRepliesSheet: View {
    @EnvironmentObject private var env: AppEnvironment
    @Environment(\.dismiss) private var dismiss
    let albumId: String
    let review: AlbumReview

    @State private var replies: [AlbumReply] = []
    @State private var page: Int32 = 0
    @State private var hasMore = false
    @State private var isLoading = false
    @State private var errorMessage: String?

    var body: some View {
        CompatNavigationStack {
            List {
                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(review.author).font(.subheadline.weight(.semibold))
                        Text(review.content).font(.body)
                    }
                }

                Section(NSLocalizedString("comments.replies_title", comment: "")) {
                    if isLoading && replies.isEmpty {
                        HStack { Spacer(); ProgressView(); Spacer() }
                    } else if let error = errorMessage, replies.isEmpty {
                        DiscoverErrorView(message: error) { Task { await loadPage(1) } }
                    } else if replies.isEmpty {
                        Text(NSLocalizedString("comments.empty", comment: "")).foregroundStyle(.secondary)
                    } else {
                        ForEach(replies, id: \.id) { reply in
                            VStack(alignment: .leading, spacing: 4) {
                                HStack {
                                    Text(reply.author).font(.subheadline.weight(.medium))
                                    if !reply.parentNickname.isEmpty {
                                        Text("▸ \(reply.parentNickname)").font(.caption).foregroundStyle(.secondary)
                                    }
                                    Spacer()
                                    Text(formatCommentDate(reply.createdAtMillis))
                                        .font(.caption2).foregroundStyle(.secondary)
                                }
                                Text(reply.content).font(.body)
                            }
                            .padding(.vertical, 2)
                        }

                        if hasMore {
                            Button {
                                Task { await loadPage(page + 1) }
                            } label: {
                                HStack {
                                    Spacer()
                                    if isLoading { ProgressView() } else { Text(NSLocalizedString("discover.load_more", comment: "")) }
                                    Spacer()
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle(NSLocalizedString("comments.replies_title", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button(NSLocalizedString("common.done", comment: "")) { dismiss() }
                }
            }
            .onAppear {
                if page == 0 && !isLoading {
                    Task { await loadPage(1) }
                }
            }
        }
    }

    private func loadPage(_ target: Int32) async {
        isLoading = true
        errorMessage = nil
        do {
            let res = try await env.core.loadAlbumReviewReplies(albumId: albumId, commentId: review.id, page: target)
            if target == 1 {
                replies = res.items
            } else {
                let existing = Set(replies.map(\.id))
                replies.append(contentsOf: res.items.filter { !existing.contains($0.id) })
            }
            page = res.page
            hasMore = res.hasMore
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }
}

// MARK: - 2. Audiobook Track Comments (声音评论)

struct TrackCommentsSheet: View {
    @EnvironmentObject private var env: AppEnvironment
    @Environment(\.dismiss) private var dismiss
    let trackId: String
    let trackTitle: String

    @State private var comments: [TrackComment] = []
    @State private var total: Int32 = 0
    @State private var page: Int32 = 0
    @State private var hasMore = false
    @State private var isLoading = false
    @State private var isPosting = false
    @State private var draft = ""
    @State private var errorMessage: String?

    private var primaryUid: String? {
        env.accountsSnapshot.accounts.first(where: { $0.primary })?.uid ?? env.accountsSnapshot.accounts.first?.uid
    }

    var body: some View {
        CompatNavigationStack {
            VStack(spacing: 0) {
                List {
                    if isLoading && comments.isEmpty {
                        HStack { Spacer(); ProgressView(NSLocalizedString("common.loading", comment: "")); Spacer() }
                            .padding(.vertical, 24)
                    } else if let error = errorMessage, comments.isEmpty {
                        DiscoverErrorView(message: error) { Task { await loadPage(1) } }
                    } else if comments.isEmpty {
                        Text(NSLocalizedString("comments.empty", comment: ""))
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 24)
                    } else {
                        ForEach(comments, id: \.id) { comment in
                            trackCommentRow(comment)
                        }

                        if hasMore {
                            Button {
                                Task { await loadPage(page + 1) }
                            } label: {
                                HStack {
                                    Spacer()
                                    if isLoading { ProgressView() } else { Text(NSLocalizedString("discover.load_more", comment: "")) }
                                    Spacer()
                                }
                            }
                        }
                    }
                }
                .listStyle(.plain)

                Divider()

                if primaryUid != nil {
                    HStack(spacing: 8) {
                        TextField(NSLocalizedString("comments.compose_placeholder", comment: ""), text: $draft)
                            .textFieldStyle(.roundedBorder)
                            .submitLabel(.send)
                            .onSubmit {
                                Task { await submitComment() }
                            }
                        Button {
                            Task { await submitComment() }
                        } label: {
                            if isPosting {
                                ProgressView()
                            } else {
                                Text(NSLocalizedString("comments.send", comment: ""))
                            }
                        }
                        .buttonStyle(.borderedProminent)
                        .disabled(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || isPosting)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(Color(.systemBackground))
                } else {
                    Text(NSLocalizedString("comments.login_to_post", comment: ""))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .padding(.vertical, 10)
                }
            }
            .navigationTitle(total > 0 ? String(format: NSLocalizedString("comments.title_count", comment: ""), total) : NSLocalizedString("comments.title", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button(NSLocalizedString("common.done", comment: "")) { dismiss() }
                }
            }
            .onAppear {
                if page == 0 && !isLoading {
                    Task { await loadPage(1) }
                }
            }
        }
    }

    private func trackCommentRow(_ comment: TrackComment) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 10) {
                AlbumCoverView(urlString: comment.avatarUrl, cornerRadius: 15)
                    .frame(width: 30, height: 30)
                VStack(alignment: .leading, spacing: 2) {
                    Text(comment.author.isEmpty ? NSLocalizedString("comments.anonymous", comment: "") : comment.author)
                        .font(.subheadline.weight(.medium))
                        .lineLimit(1)
                    let dateText = formatCommentDate(comment.createdAtMillis?.int64Value)
                    if !dateText.isEmpty {
                        Text(dateText).font(.caption2).foregroundStyle(.secondary)
                    }
                }
                Spacer()
                if primaryUid != nil {
                    Button {
                        Task { await toggleLike(comment) }
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: comment.liked ? "hand.thumbsup.fill" : "hand.thumbsup")
                            if comment.likes > 0 {
                                Text(formatCompactCount(comment.likes))
                            }
                        }
                        .font(.caption)
                        .foregroundColor(comment.liked ? .accentColor : .secondary)
                    }
                    .buttonStyle(.plain)
                } else if comment.likes > 0 {
                    Label(formatCompactCount(comment.likes), systemImage: "hand.thumbsup")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }

                if let uid = primaryUid, !comment.uid.isEmpty, comment.uid == uid {
                    Button(role: .destructive) {
                        Task { await deleteComment(comment) }
                    } label: {
                        Image(systemName: "trash")
                            .font(.caption)
                    }
                    .buttonStyle(.plain)
                }
            }

            Text(comment.content)
                .font(.body)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.vertical, 4)
    }

    private func loadPage(_ target: Int32) async {
        isLoading = true
        errorMessage = nil
        do {
            let res = try await env.core.loadTrackComments(trackId: trackId, page: target)
            if target == 1 {
                comments = res.items
            } else {
                let existing = Set(comments.map(\.id))
                comments.append(contentsOf: res.items.filter { !existing.contains($0.id) })
            }
            total = res.total
            page = res.page
            hasMore = res.hasMore
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }

    private func submitComment() async {
        let text = draft.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return }
        isPosting = true
        do {
            try await env.core.postTrackComment(trackId: trackId, content: text)
            draft = ""
            await loadPage(1)
        } catch {
            errorMessage = error.localizedDescription
        }
        isPosting = false
    }

    private func toggleLike(_ comment: TrackComment) async {
        let next = !comment.liked
        do {
            try await env.core.setTrackCommentLiked(trackId: trackId, comment: comment, liked: next)
            await loadPage(1)
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func deleteComment(_ comment: TrackComment) async {
        do {
            try await env.core.deleteTrackComment(trackId: trackId, comment: comment)
            comments.removeAll { $0.id == comment.id }
            total = max(0, total - 1)
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

// MARK: - 3. Music Song Comments (歌曲评论)

struct MusicCommentsSheet: View {
    @EnvironmentObject private var env: AppEnvironment
    @Environment(\.dismiss) private var dismiss
    let song: MusicItem

    @State private var comments: [MusicComment] = []
    @State private var page = 0
    @State private var isEnd = true
    @State private var isLoading = false
    @State private var errorMessage: String?

    var body: some View {
        CompatNavigationStack {
            List {
                if !env.musicCatalog.supportsComments(platform: song.platform) {
                    Text(NSLocalizedString("comments.music_unsupported", comment: ""))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .padding(.vertical, 24)
                } else if isLoading && comments.isEmpty {
                    HStack { Spacer(); ProgressView(NSLocalizedString("common.loading", comment: "")); Spacer() }
                        .padding(.vertical, 24)
                } else if let error = errorMessage, comments.isEmpty {
                    DiscoverErrorView(message: error) { Task { await loadPage(1) } }
                } else if comments.isEmpty {
                    Text(NSLocalizedString("comments.empty", comment: ""))
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 24)
                } else {
                    ForEach(comments) { item in
                        musicCommentRow(item)
                    }

                    if !isEnd {
                        Button {
                            Task { await loadPage(page + 1) }
                        } label: {
                            HStack {
                                Spacer()
                                if isLoading { ProgressView() } else { Text(NSLocalizedString("discover.load_more", comment: "")) }
                                Spacer()
                            }
                        }
                    }
                }
            }
            .listStyle(.plain)
            .navigationTitle(NSLocalizedString("comments.title", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button(NSLocalizedString("common.done", comment: "")) { dismiss() }
                }
            }
            .onAppear {
                if page == 0 && !isLoading && env.musicCatalog.supportsComments(platform: song.platform) {
                    Task { await loadPage(1) }
                }
            }
        }
    }

    private func musicCommentRow(_ item: MusicComment) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 10) {
                AlbumCoverView(urlString: item.avatar, cornerRadius: 15)
                    .frame(width: 30, height: 30)
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.nickName.isEmpty ? NSLocalizedString("comments.anonymous", comment: "") : item.nickName)
                        .font(.subheadline.weight(.medium))
                        .lineLimit(1)
                    let meta = [formatCommentDate(item.createAt), item.location ?? ""].filter { !$0.isEmpty }.joined(separator: " · ")
                    if !meta.isEmpty {
                        Text(meta).font(.caption2).foregroundStyle(.secondary)
                    }
                }
                Spacer()
                if let like = item.like, like > 0 {
                    Label(formatCompactCount(like), systemImage: "hand.thumbsup")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
            }

            Text(item.comment)
                .font(.body)
                .fixedSize(horizontal: false, vertical: true)

            if !item.replies.isEmpty {
                VStack(alignment: .leading, spacing: 6) {
                    ForEach(item.replies.prefix(3)) { reply in
                        Text("\(reply.nickName): \(reply.comment)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(8)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.secondary.opacity(0.08))
                .clipShape(RoundedRectangle(cornerRadius: 8))
            }
        }
        .padding(.vertical, 4)
    }

    private func loadPage(_ target: Int) async {
        isLoading = true
        errorMessage = nil
        do {
            let res = try await env.musicCatalog.fetchMusicComments(song: song, page: target)
            if target == 1 {
                comments = res.items
            } else {
                let existing = Set(comments.map(\.id))
                comments.append(contentsOf: res.items.filter { !existing.contains($0.id) })
            }
            page = target
            isEnd = res.isEnd || res.items.isEmpty
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }
}
