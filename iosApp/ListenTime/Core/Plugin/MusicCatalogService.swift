import Foundation

struct LyricSearchTarget: Identifiable, Equatable, Hashable {
    let platform: String
    let searchType: MusicSearchType

    var id: String { "\(platform)::\(searchType.rawValue)" }
}

/// High-level MusicFree catalog, media source resolution, and upgraded lyric pipeline mirroring
/// upstream v0.2.5 (`chosen` -> `cache` -> `own plugin` -> `alternative` -> `cross-source smart match` + manual search).
@MainActor
final class MusicCatalogService {
    private static let defaultTagTitle = "默认"
    private static let maxCachedSongs = 400
    private static let maxCrossLyricPlugins = 4

    private let manager: PluginManager
    private let cacheURL: URL
    private let chosenLyricsURL: URL
    private var mediaCache: [String: [String: ResolvedMediaSource]] = [:]
    private var lyricCache: [String: LyricSource] = [:]
    private var chosenLyrics: [String: LyricSource] = [:]

    init(manager: PluginManager) {
        self.manager = manager
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        let baseDir = appSupport.appendingPathComponent("ListenTime", isDirectory: true)
        self.cacheURL = baseDir.appendingPathComponent("music-media-cache.json")
        self.chosenLyricsURL = baseDir.appendingPathComponent("chosen-lyrics.json")
        loadMediaCache()
        loadChosenLyrics()
    }

    // MARK: - Browse: Sheets & Top Lists

    func sheetTags(platform: String) async throws -> SheetTags {
        guard let root = try await call(platform: platform, method: "getRecommendSheetTags")?.objectValue else {
            return SheetTags(pinned: [], groups: [])
        }
        let pinned = root.array("pinned").compactMap(parseTag)
        let groups: [SheetTagGroup] = root.array("data").enumerated().compactMap { idx, element in
            guard let group = element.objectValue else { return nil }
            let tags = group.array("data").compactMap(parseTag)
            guard !tags.isEmpty else { return nil }
            let title = group.text("title") ?? ""
            return SheetTagGroup(id: "\(idx)-\(title)", title: title, tags: tags)
        }
        return SheetTags(pinned: pinned, groups: groups)
    }

    func sheets(platform: String, tag: SheetTag?, page: Int) async throws -> PluginPage<MusicSheet> {
        let arg: [String: JSONValue] = tag?.raw ?? [
            "title": .string(Self.defaultTagTitle),
            "id": .string(""),
        ]
        guard let reply = try await call(platform: platform, method: "getRecommendSheetsByTag", args: [.object(arg), .number(Double(page))]) else {
            return .end
        }
        guard let root = reply.objectValue else { throw PluginCallError.empty }
        let items = root.array("data").compactMap { $0.objectValue }.compactMap { MusicSheet.from(raw: $0, platform: platform) }
        return PluginPage(items: items, isEnd: root.isEndFlag)
    }

    func topLists(platform: String) async throws -> [SheetGroup] {
        guard let reply = try await call(platform: platform, method: "getTopLists") else {
            return []
        }
        guard let array = reply.arrayValue else { throw PluginCallError.empty }
        return array.enumerated().compactMap { idx, element in
            guard let group = element.objectValue else { return nil }
            let sheets = group.array("data").compactMap { $0.objectValue }.compactMap { MusicSheet.from(raw: $0, platform: platform) }
            guard !sheets.isEmpty else { return nil }
            let title = group.text("title") ?? ""
            return SheetGroup(id: "\(idx)-\(title)", title: title, sheets: sheets)
        }
    }

    func topListDetail(sheet: MusicSheet, page: Int) async throws -> SongListPage<MusicSheet> {
        guard let reply = try await call(platform: sheet.platform, method: "getTopListDetail", args: [.object(sheet.raw), .number(Double(page))]) else {
            return SongListPage(item: sheet, songs: .end)
        }
        guard let root = reply.objectValue else { throw PluginCallError.empty }
        let updatedItem: MusicSheet? = page <= 1 ? merge(base: sheet.raw, overlay: root["topListItem"]).flatMap { MusicSheet.from(raw: $0, platform: sheet.platform) } : nil
        return SongListPage(item: updatedItem ?? sheet, songs: parseSongs(from: root, platform: sheet.platform))
    }

    func sheetDetail(sheet: MusicSheet, page: Int) async throws -> SongListPage<MusicSheet> {
        guard let reply = try await call(platform: sheet.platform, method: "getMusicSheetInfo", args: [.object(sheet.raw), .number(Double(page))]) else {
            let embedded = parseSongsArray(sheet.raw.array("musicList"), platform: sheet.platform)
            return SongListPage(item: sheet, songs: PluginPage(items: embedded, isEnd: true))
        }
        guard let root = reply.objectValue else { throw PluginCallError.empty }
        let updatedItem: MusicSheet? = page <= 1 ? merge(base: sheet.raw, overlay: root["sheetItem"]).flatMap { MusicSheet.from(raw: $0, platform: sheet.platform) } : nil
        return SongListPage(item: updatedItem ?? sheet, songs: parseSongs(from: root, platform: sheet.platform))
    }

    func albumDetail(album: MusicAlbum, page: Int) async throws -> SongListPage<MusicAlbum> {
        guard let reply = try await call(platform: album.platform, method: "getAlbumInfo", args: [.object(album.raw), .number(Double(page))]) else {
            let embedded = parseSongsArray(album.raw.array("musicList"), platform: album.platform, albumTitle: album.title)
            return SongListPage(item: album, songs: PluginPage(items: embedded, isEnd: true))
        }
        guard let root = reply.objectValue else { throw PluginCallError.empty }
        let updatedItem: MusicAlbum? = page <= 1 ? merge(base: album.raw, overlay: root["albumItem"]).flatMap { MusicAlbum.from(raw: $0, platform: album.platform) } : nil
        let songs = parseSongsArray(root.array("musicList"), platform: album.platform, albumTitle: album.title)
        return SongListPage(item: updatedItem ?? album, songs: PluginPage(items: songs, isEnd: root.isEndFlag))
    }

    func artistSongs(artist: MusicArtist, page: Int) async throws -> PluginPage<MusicItem> {
        guard let root = try await call(platform: artist.platform, method: "getArtistWorks", args: [.object(artist.raw), .number(Double(page)), .string("music")])?.objectValue else {
            return .end
        }
        let items = root.array("data").compactMap { $0.objectValue }.compactMap { MusicItem.from(raw: $0, platform: artist.platform) }
        return PluginPage(items: items, isEnd: root.isEndFlag)
    }

    func artistAlbums(artist: MusicArtist, page: Int) async throws -> PluginPage<MusicAlbum> {
        guard let root = try await call(platform: artist.platform, method: "getArtistWorks", args: [.object(artist.raw), .number(Double(page)), .string("album")])?.objectValue else {
            return .end
        }
        let items = root.array("data").compactMap { $0.objectValue }.compactMap { MusicAlbum.from(raw: $0, platform: artist.platform) }
        return PluginPage(items: items, isEnd: root.isEndFlag)
    }

    // MARK: - Search

    func searchSongs(platform: String, query: String, page: Int) async throws -> PluginPage<MusicItem> {
        try await searchMusicItems(platform: platform, type: .music, query: query, page: page)
    }

    func searchLyrics(platform: String, type: MusicSearchType, query: String, page: Int) async throws -> PluginPage<MusicItem> {
        try await searchMusicItems(platform: platform, type: type, query: query, page: page)
    }

    private func searchMusicItems(platform: String, type: MusicSearchType, query: String, page: Int) async throws -> PluginPage<MusicItem> {
        guard let root = try await call(platform: platform, method: "search", args: [.string(query), .number(Double(page)), .string(type.rawValue)])?.objectValue else {
            return .end
        }
        let items = root.array("data").compactMap { $0.objectValue }.compactMap { MusicItem.from(raw: $0, platform: platform) }
        return PluginPage(items: items, isEnd: root.isEndFlag)
    }

    func searchAlbums(platform: String, query: String, page: Int) async throws -> PluginPage<MusicAlbum> {
        guard let root = try await call(platform: platform, method: "search", args: [.string(query), .number(Double(page)), .string("album")])?.objectValue else {
            return .end
        }
        let items = root.array("data").compactMap { $0.objectValue }.compactMap { MusicAlbum.from(raw: $0, platform: platform) }
        return PluginPage(items: items, isEnd: root.isEndFlag)
    }

    func searchArtists(platform: String, query: String, page: Int) async throws -> PluginPage<MusicArtist> {
        guard let root = try await call(platform: platform, method: "search", args: [.string(query), .number(Double(page)), .string("artist")])?.objectValue else {
            return .end
        }
        let items = root.array("data").compactMap { $0.objectValue }.compactMap { MusicArtist.from(raw: $0, platform: platform) }
        return PluginPage(items: items, isEnd: root.isEndFlag)
    }

    func searchSheets(platform: String, query: String, page: Int) async throws -> PluginPage<MusicSheet> {
        guard let root = try await call(platform: platform, method: "search", args: [.string(query), .number(Double(page)), .string("sheet")])?.objectValue else {
            return .end
        }
        let items = root.array("data").compactMap { $0.objectValue }.compactMap { MusicSheet.from(raw: $0, platform: platform) }
        return PluginPage(items: items, isEnd: root.isEndFlag)
    }

    // MARK: - Media Source Resolution

    func resolveMediaSource(song: MusicItem, quality: String = "standard") async -> ResolvedMediaSource? {
        guard let own = manager.installedPlugin(for: song.platform), own.enabled else { return nil }
        let cacheControl = own.info.cacheControl
        if cacheControl == "cache", let cached = mediaCache[song.key]?[quality] {
            return cached
        }

        let parser: InstalledPlugin
        if let altName = own.meta.alternative,
           let alt = manager.installedPlugin(for: altName),
           alt.enabled,
           alt.supportsMethod("getMediaSource") {
            parser = alt
        } else {
            parser = own
        }

        if !parser.supportsMethod("getMediaSource") {
            let directUrl = song.qualityUrl(quality) ?? song.raw.nonEmptyText("url")
            return directUrl.map { authorizedSource(url: $0, headers: [:], quality: quality) }
        }

        for attempt in 0..<2 {
            do {
                guard let host = manager.host(for: parser.platform) else { return nil }
                let reply = try await host.call(method: "getMediaSource", args: [.object(song.raw), .string(quality)])
                let urlString: String?
                var headers: [String: String] = [:]
                if let obj = reply?.objectValue {
                    urlString = obj.nonEmptyText("url")
                    if let hObj = obj.object("headers") {
                        for (k, v) in hObj {
                            if let s = v.stringValue { headers[k] = s }
                        }
                    }
                    if let ua = obj.nonEmptyText("userAgent"),
                       !headers.keys.contains(where: { $0.caseInsensitiveCompare("user-agent") == .orderedSame }) {
                        headers["User-Agent"] = ua
                    }
                } else {
                    urlString = song.qualityUrl(quality)
                }

                guard let finalUrl = urlString, !finalUrl.isEmpty else { return nil }
                let source = authorizedSource(url: finalUrl, headers: headers, quality: quality)
                if cacheControl != "no-store" {
                    saveCachedSource(source, for: song.key)
                }
                return source
            } catch is CancellationError {
                return nil
            } catch {
                if attempt == 0 {
                    try? await Task.sleep(nanoseconds: 150_000_000)
                }
            }
        }
        return nil
    }

    // MARK: - Upgraded Lyrics Pipeline (v0.2.5)

    /// Plugins available for manual lyric search: dedicated `lyric` search plugins first,
    /// followed by all enabled plugins supporting `getLyric` + `search(music)`.
    func lyricSearchTargets() -> [LyricSearchTarget] {
        let enabled = manager.enabledPlugins.filter { $0.supportsMethod("search") }
        let dedicated = enabled
            .filter { $0.supportsSearch(.lyric) }
            .map { LyricSearchTarget(platform: $0.platform, searchType: .lyric) }
        let dedicatedSet = Set(dedicated.map(\.platform))
        let fallback = enabled
            .filter { !dedicatedSet.contains($0.platform) && $0.supportsMethod("getLyric") && $0.supportsSearch(.music) }
            .map { LyricSearchTarget(platform: $0.platform, searchType: .music) }
        return dedicated + fallback
    }

    /// Resolves lyrics in order: user-chosen -> cache -> own plugin -> alternative plugin -> cross-source smart match.
    func fetchLyric(song: MusicItem, autoComplete: Bool = true) async -> LyricSource? {
        if let chosen = chosenLyrics[song.key], chosen.hasDisplayableLines {
            return chosen
        }
        if let cached = lyricCache[song.key], cached.hasDisplayableLines {
            return cached
        }

        // 1. Song's own plugin
        if let ownFound = await fetchLyricDirect(platform: song.platform, song: song), ownFound.hasDisplayableLines {
            lyricCache[song.key] = ownFound
            return ownFound
        }

        // 2. Alternative resolver plugin (if configured & supports getLyric)
        if let own = manager.installedPlugin(for: song.platform),
           let altName = own.meta.alternative,
           altName != song.platform,
           let alt = manager.installedPlugin(for: altName),
           alt.enabled,
           alt.supportsMethod("getLyric"),
           let altFound = await fetchLyricDirect(platform: altName, song: song),
           altFound.hasDisplayableLines {
            lyricCache[song.key] = altFound
            return altFound
        }

        // 3. Cross-source smart auto-completion across other enabled plugins
        if autoComplete, !song.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            if let cross = await fetchCrossSourceLyric(for: song), cross.hasDisplayableLines {
                lyricCache[song.key] = cross
                return cross
            }
        }

        return nil
    }

    /// Permanently binds the lyric of `match` (from manual lyric search) to `song`.
    func chooseLyric(for song: MusicItem, from match: MusicItem) async -> LyricSource? {
        let found: LyricSource?
        if let cached = lyricCache[match.key], cached.hasDisplayableLines {
            found = cached
        } else {
            found = await fetchLyricDirect(platform: match.platform, song: match)
        }
        guard let valid = found, valid.hasDisplayableLines else { return nil }
        chosenLyrics[song.key] = valid
        lyricCache[song.key] = valid
        saveChosenLyrics()
        return valid
    }

    func clearCaches() {
        mediaCache.removeAll()
        lyricCache.removeAll()
        try? FileManager.default.removeItem(at: cacheURL)
    }

    func clearChosenLyrics() {
        chosenLyrics.removeAll()
        try? FileManager.default.removeItem(at: chosenLyricsURL)
    }

    func cachedMediaCount() -> Int {
        mediaCache.count
    }

    private func fetchCrossSourceLyric(for song: MusicItem) async -> LyricSource? {
        let searchers = manager.enabledPlugins.filter { plugin in
            plugin.platform != song.platform &&
            plugin.supportsMethod("getLyric") &&
            plugin.supportsMethod("search") &&
            plugin.supportsSearch(.music)
        }.prefix(Self.maxCrossLyricPlugins)

        guard !searchers.isEmpty else { return nil }
        let firstArtist = splitFirstArtist(song.artist)
        let query = [song.title.trimmingCharacters(in: .whitespacesAndNewlines), firstArtist]
            .filter { !$0.isEmpty }
            .joined(separator: " ")
        guard !query.isEmpty else { return nil }

        var scoredCandidates: [(MusicItem, Double)] = []
        for plugin in searchers {
            if Task.isCancelled { return nil }
            guard let page = try? await searchSongs(platform: plugin.platform, query: query, page: 1) else {
                continue
            }
            for cand in page.items {
                let score = scoreMatch(target: song, candidate: cand)
                if score >= 0.55 {
                    scoredCandidates.append((cand, score))
                }
            }
        }

        let top = scoredCandidates.sorted { $0.1 > $1.1 }.prefix(3)
        for (cand, _) in top {
            if Task.isCancelled { return nil }
            if let found = await fetchLyricDirect(platform: cand.platform, song: cand), found.hasDisplayableLines {
                return found
            }
        }
        return nil
    }

    private func fetchLyricDirect(platform: String, song: MusicItem) async -> LyricSource? {
        guard let host = manager.host(for: platform) else {
            return await fallbackEmbeddedLyric(song)
        }
        let reply = try? await host.call(method: "getLyric", args: [.object(song.raw)])
        guard let obj = reply?.objectValue else {
            return await fallbackEmbeddedLyric(song)
        }

        var rawLrc = obj.nonEmptyText("rawLrc") ?? obj.nonEmptyText("lyric") ?? song.raw.nonEmptyText("rawLrc")
        let translation = obj.nonEmptyText("translation") ?? obj.nonEmptyText("tlyric")
        if rawLrc == nil && translation == nil {
            if let link = obj.nonEmptyText("lrc") ?? song.raw.nonEmptyText("lrc") {
                if link.lowercased().hasPrefix("http") {
                    rawLrc = await downloadLyricText(from: link)
                } else {
                    rawLrc = link
                }
            }
        }
        let source = LyricSource(rawLrc: rawLrc, translation: translation)
        return source.isEmpty ? nil : source
    }

    private func fallbackEmbeddedLyric(_ song: MusicItem) async -> LyricSource? {
        if let raw = song.raw.nonEmptyText("rawLrc") {
            return LyricSource(rawLrc: raw, translation: nil)
        }
        if let link = song.raw.nonEmptyText("lrc") {
            let text = link.lowercased().hasPrefix("http") ? await downloadLyricText(from: link) : link
            let source = LyricSource(rawLrc: text, translation: nil)
            return source.isEmpty ? nil : source
        }
        return nil
    }

    private func normalizeText(_ s: String) -> String {
        s.folding(options: [.caseInsensitive, .diacriticInsensitive, .widthInsensitive], locale: .current)
            .filter { !$0.isWhitespace && !$0.isPunctuation }
    }

    private func splitFirstArtist(_ artist: String) -> String {
        let separators = CharacterSet(charactersIn: "&、/,，")
        return artist
            .components(separatedBy: separators)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .first { !$0.isEmpty } ?? ""
    }

    private func scoreMatch(target: MusicItem, candidate: MusicItem) -> Double {
        let tTitle = normalizeText(target.title)
        let cTitle = normalizeText(candidate.title)
        guard !tTitle.isEmpty, !cTitle.isEmpty else { return 0 }

        var score: Double = 0
        if tTitle == cTitle {
            score += 0.65
        } else if cTitle.contains(tTitle) || tTitle.contains(cTitle) {
            score += 0.45
        } else {
            return 0
        }

        let tArtist = normalizeText(splitFirstArtist(target.artist))
        let cArtist = normalizeText(candidate.artist)
        if !tArtist.isEmpty && !cArtist.isEmpty {
            if cArtist.contains(tArtist) || tArtist.contains(cArtist) {
                score += 0.35
            }
        } else {
            score += 0.15
        }
        return score
    }

    // MARK: - Private Helpers

    private func call(platform: String, method: String, args: [JSONValue] = []) async throws -> JSONValue? {
        guard let host = manager.host(for: platform) else {
            throw PluginCallError.unavailable
        }
        return try await host.call(method: method, args: args)
    }

    private func parseTag(_ element: JSONValue) -> SheetTag? {
        guard let raw = element.objectValue, let id = raw.text("id") else { return nil }
        return SheetTag(id: id, title: raw.text("title") ?? "", raw: raw)
    }

    private func parseSongs(from root: [String: JSONValue], platform: String) -> PluginPage<MusicItem> {
        PluginPage(items: parseSongsArray(root.array("musicList"), platform: platform), isEnd: root.isEndFlag)
    }

    private func parseSongsArray(_ array: [JSONValue], platform: String, albumTitle: String? = nil) -> [MusicItem] {
        array.compactMap { element in
            guard var raw = element.objectValue else { return nil }
            if let albumTitle {
                raw["album"] = .string(albumTitle)
            }
            return MusicItem.from(raw: raw, platform: platform)
        }
    }

    private func merge(base: [String: JSONValue], overlay: JSONValue?) -> [String: JSONValue]? {
        guard let extra = overlay?.objectValue else { return base }
        var combined = base
        for (k, v) in extra {
            combined[k] = v
        }
        return combined
    }

    private func authorizedSource(url: String, headers: [String: String], quality: String) -> ResolvedMediaSource {
        guard var components = URLComponents(string: url),
              let user = components.user, !user.isEmpty,
              let password = components.password, !password.isEmpty else {
            return ResolvedMediaSource(url: url, headers: headers, quality: quality)
        }
        let token = Data("\(user):\(password)".utf8).base64EncodedString()
        components.user = nil
        components.password = nil
        var nextHeaders = headers
        nextHeaders["Authorization"] = "Basic \(token)"
        return ResolvedMediaSource(url: components.url?.absoluteString ?? url, headers: nextHeaders, quality: quality)
    }

    private func downloadLyricText(from urlString: String) async -> String? {
        guard let url = URL(string: urlString) else { return nil }
        var request = URLRequest(url: url, timeoutInterval: 5)
        request.cachePolicy = .reloadIgnoringLocalCacheData
        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse,
                  (200..<300).contains(http.statusCode),
                  data.count <= 1024 * 1024 else {
                return nil
            }
            return String(data: data, encoding: .utf8) ?? String(decoding: data, as: UTF8.self)
        } catch {
            return nil
        }
    }

    private func loadMediaCache() {
        guard let data = try? Data(contentsOf: cacheURL),
              let decoded = try? JSONDecoder().decode([String: [String: ResolvedMediaSource]].self, from: data) else {
            return
        }
        mediaCache = decoded
    }

    private func saveCachedSource(_ source: ResolvedMediaSource, for songKey: String) {
        if mediaCache.count >= Self.maxCachedSongs {
            let dropKeys = Array(mediaCache.keys.prefix(Self.maxCachedSongs / 2))
            for k in dropKeys { mediaCache.removeValue(forKey: k) }
        }
        var perQuality = mediaCache[songKey] ?? [:]
        perQuality[source.quality] = source
        mediaCache[songKey] = perQuality
        do {
            try FileManager.default.createDirectory(at: cacheURL.deletingLastPathComponent(), withIntermediateDirectories: true)
            let data = try JSONEncoder().encode(mediaCache)
            try data.write(to: cacheURL, options: [.atomic])
        } catch {
            // Non-fatal cache write error.
        }
    }

    private func loadChosenLyrics() {
        guard let data = try? Data(contentsOf: chosenLyricsURL),
              let decoded = try? JSONDecoder().decode([String: LyricSource].self, from: data) else {
            return
        }
        chosenLyrics = decoded
    }

    private func saveChosenLyrics() {
        do {
            try FileManager.default.createDirectory(at: chosenLyricsURL.deletingLastPathComponent(), withIntermediateDirectories: true)
            let data = try JSONEncoder().encode(chosenLyrics)
            try data.write(to: chosenLyricsURL, options: [.atomic])
        } catch {
            // Non-fatal persistence error.
        }
    }
}
