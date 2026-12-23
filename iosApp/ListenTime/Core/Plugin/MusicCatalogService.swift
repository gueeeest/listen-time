import Foundation

struct LyricSearchTarget: Identifiable, Equatable, Hashable {
    let platform: String
    let displayName: String
    let searchType: MusicSearchType

    var id: String { "\(platform)::\(searchType.rawValue)" }
}

/// High-level multi-protocol (MusicFree + LX + Ceru) catalog, playback resolver routing,
/// stream failover, upgraded lyric pipeline, and music comments service.
@MainActor
final class MusicCatalogService {
    private static let defaultTagTitle = "默认"
    private static let maxCachedSongs = 400
    private static let maxCrossPlugins = 4
    private static let crossMatchThreshold = 0.62
    private static let maxCommentDepth = 4

    private let manager: PluginManager
    private let cacheURL: URL
    private let chosenLyricsURL: URL
    private var mediaCache: [String: [String: ResolvedMediaSource]] = [:]
    private var lyricCache: [String: LyricSource] = [:]
    private var chosenLyrics: [String: LyricSource] = [:]
    private var songResolverOverrides: [String: String] = [:]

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

    // MARK: - Multi-Protocol Playback Resolution & Routing

    func setSongResolverOverride(songKey: String, resolverPlatform: String?) {
        if let resolverPlatform, !resolverPlatform.isEmpty {
            songResolverOverrides[songKey] = resolverPlatform
        } else {
            songResolverOverrides.removeValue(forKey: songKey)
        }
    }

    func songResolverOverride(songKey: String) -> String? {
        songResolverOverrides[songKey]
    }

    func availableResolvers(for song: MusicItem) -> [InstalledPlugin] {
        let installed = manager.enabledPlugins
        let own = installed.first { $0.platform == song.platform }
        guard let key = inferMusicPlatformKey(song: song, plugin: own) else { return [] }
        return installed.filter { plugin in
            plugin.platform != song.platform &&
            plugin.supportsMethod("getMediaSource") &&
            plugin.matchesPlatformKey(key)
        }
    }

    func resolveMediaSource(
        song: MusicItem,
        qualities: [String]
    ) async -> (source: ResolvedMediaSource, resolverPlatform: String?)? {
        let installed = manager.enabledPlugins
        let own = installed.first { $0.platform == song.platform }
        let platformKey = inferMusicPlatformKey(song: song, plugin: own)
        let config = manager.routing
        let override = songResolverOverrides[song.key]
        let candidates = buildResolverCandidates(
            song: song,
            own: own,
            installed: installed,
            platformKey: platformKey,
            config: config,
            override: override
        )
        let cacheControl = own?.info.cacheControl ?? "no-cache"

        // Tier 1 & 2: External resolver chain + song's own plugin across requested qualities.
        for candidate in candidates {
            for quality in qualities {
                if Task.isCancelled { return nil }
                if let resolved = await resolveFromCandidate(
                    candidate: candidate,
                    song: song,
                    quality: quality,
                    platformKey: platformKey,
                    cacheControl: cacheControl
                ) {
                    let resolverId = candidate.platform == song.platform ? nil : candidate.platform
                    return (resolved, resolverId)
                }
            }
        }

        // Tier 3: Universal cross-source smart match across other enabled catalog plugins.
        if override == nil,
           config.crossSourceFallback,
           !isPrivateOrDirectTrack(song),
           !song.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            if let cross = await resolveCrossSource(song: song, qualities: qualities, installed: installed, config: config) {
                return cross
            }
        }

        return nil
    }

    private func buildResolverCandidates(
        song: MusicItem,
        own: InstalledPlugin?,
        installed: [InstalledPlugin],
        platformKey: String?,
        config: ResolverRoutingConfig,
        override: String?
    ) -> [InstalledPlugin] {
        var result: [InstalledPlugin] = []
        var seen = Set<String>()

        func append(_ plugin: InstalledPlugin?) {
            guard let plugin, plugin.enabled, seen.insert(plugin.platform).inserted else { return }
            result.append(plugin)
        }

        // 1. Session override from player
        if let override {
            if override == ResolverRoutingConfig.routeOwn {
                append(own)
                return result
            }
            if let picked = installed.first(where: { $0.platform == override && $0.supportsMethod("getMediaSource") }) {
                append(picked)
            }
            append(own)
            return result
        }

        // 2. Per-source configured route
        if let key = platformKey, let route = config.sourceRoutes[key] {
            if route == ResolverRoutingConfig.routeOwn {
                append(own)
            } else {
                append(installed.first { $0.platform == route && $0.supportsMethod("getMediaSource") })
            }
        }

        // 3. Per-plugin alternative source
        if let altName = own?.meta.alternative {
            append(installed.first { $0.platform == altName && $0.supportsMethod("getMediaSource") })
        }

        // 4. Global default resolver (if it supports this platform key)
        if let key = platformKey, let defaultRes = config.defaultResolver {
            if let res = installed.first(where: {
                $0.platform == defaultRes && $0.supportsMethod("getMediaSource") && $0.matchesPlatformKey(key)
            }) {
                append(res)
            }
        }

        // 5. Other dedicated resolver plugins (LX / Ceru resolvers) matching this platform key
        if let key = platformKey {
            for plugin in installed where plugin.isResolver && plugin.supportsMethod("getMediaSource") && plugin.matchesPlatformKey(key) {
                append(plugin)
            }
        }

        // 6. Song's own catalog plugin
        append(own)

        // 7. Backup same-platform catalog plugins that can resolve media
        if let key = platformKey {
            for plugin in installed where plugin.supportsMethod("getMediaSource") && plugin.matchesPlatformKey(key) {
                append(plugin)
            }
        }

        return result
    }

    private func resolveFromCandidate(
        candidate: InstalledPlugin,
        song: MusicItem,
        quality: String,
        platformKey: String?,
        cacheControl: String
    ) async -> ResolvedMediaSource? {
        let cacheKey = "\(song.key)::\(candidate.platform)"
        if cacheControl == "cache", let cached = mediaCache[cacheKey]?[quality] {
            return cached
        }

        if !candidate.supportsMethod("getMediaSource") {
            let directUrl = song.qualityUrl(quality) ?? song.raw.nonEmptyText("url")
            return directUrl.map { authorizedSource(url: $0, headers: [:], quality: quality) }
        }

        var args: [JSONValue] = [.object(song.raw), .string(quality)]
        if candidate.protocolType == .lx, let key = platformKey {
            let exactKey = candidate.info.resolverSources.keys.first {
                normalizePlatformKey($0) == key || $0.caseInsensitiveCompare(key) == .orderedSame
            } ?? key
            args.append(.string(exactKey))
        }

        for attempt in 0..<2 {
            do {
                guard let host = manager.host(for: candidate.platform) else { return nil }
                let reply = try await host.call(method: "getMediaSource", args: args)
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
                    urlString = candidate.platform == song.platform ? song.qualityUrl(quality) : nil
                }

                guard let finalUrl = urlString, !finalUrl.isEmpty else { return nil }
                let source = authorizedSource(url: finalUrl, headers: headers, quality: quality)
                if cacheControl != "no-store" {
                    saveCachedSource(source, for: cacheKey)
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

    private func resolveCrossSource(
        song: MusicItem,
        qualities: [String],
        installed: [InstalledPlugin],
        config: ResolverRoutingConfig
    ) async -> (source: ResolvedMediaSource, resolverPlatform: String?)? {
        let searchers = installed.filter { plugin in
            plugin.isCatalog &&
            plugin.platform != song.platform &&
            plugin.supportsSearch(.music)
        }.prefix(Self.maxCrossPlugins)

        guard !searchers.isEmpty else { return nil }
        let firstArtist = splitMusicArtists(song.artist).first ?? ""
        let query = [song.title.trimmingCharacters(in: .whitespacesAndNewlines), firstArtist]
            .filter { !$0.isEmpty }
            .joined(separator: " ")
        guard !query.isEmpty else { return nil }

        var scored: [(MusicItem, Double)] = []
        for plugin in searchers {
            if Task.isCancelled { return nil }
            guard let page = try? await searchSongs(platform: plugin.platform, query: query, page: 1) else { continue }
            for cand in page.items {
                let score = scoreTrackMatch(target: song, candidate: cand)
                if score >= Self.crossMatchThreshold {
                    scored.append((cand, score))
                }
            }
        }

        for (cand, _) in scored.sorted(by: { $0.1 > $1.1 }).prefix(3) {
            if Task.isCancelled { return nil }
            let own = installed.first { $0.platform == cand.platform }
            let key = inferMusicPlatformKey(song: cand, plugin: own)
            let subCandidates = buildResolverCandidates(
                song: cand,
                own: own,
                installed: installed,
                platformKey: key,
                config: config,
                override: nil
            )
            for candidate in subCandidates {
                for q in qualities {
                    if let resolved = await resolveFromCandidate(
                        candidate: candidate,
                        song: cand,
                        quality: q,
                        platformKey: key,
                        cacheControl: "no-store"
                    ) {
                        return (resolved, candidate.platform)
                    }
                }
            }
        }
        return nil
    }

    // MARK: - Upgraded Lyrics Pipeline (v0.2.5+)

    func lyricSearchTargets() -> [LyricSearchTarget] {
        let enabled = manager.enabledCatalogPlugins.filter { $0.supportsMethod("search") }
        let dedicated = enabled
            .filter { $0.supportsSearch(.lyric) }
            .map { LyricSearchTarget(platform: $0.platform, displayName: $0.displayName, searchType: .lyric) }
        let dedicatedSet = Set(dedicated.map(\.platform))
        let fallback = enabled
            .filter { !dedicatedSet.contains($0.platform) && $0.supportsMethod("getLyric") && $0.supportsSearch(.music) }
            .map { LyricSearchTarget(platform: $0.platform, displayName: $0.displayName, searchType: .music) }
        return dedicated + fallback
    }

    func fetchLyric(song: MusicItem, activeResolverPlatform: String? = nil, autoComplete: Bool = true) async -> LyricSource? {
        if let chosen = chosenLyrics[song.key], chosen.hasDisplayableLines {
            return chosen
        }
        if let cached = lyricCache[song.key], cached.hasDisplayableLines {
            return cached
        }

        let own = manager.installedPlugin(for: song.platform)
        let sourceKey = inferMusicPlatformKey(song: song, plugin: own)

        // 1. Song's own plugin
        if let ownFound = await fetchLyricDirect(platform: song.platform, song: song, platformKey: sourceKey), ownFound.hasDisplayableLines {
            lyricCache[song.key] = ownFound
            return ownFound
        }

        // 2. Active playback resolver (e.g. LX script supporting `lyric`)
        if let resolver = activeResolverPlatform,
           resolver != song.platform,
           let resPlugin = manager.installedPlugin(for: resolver),
           resPlugin.enabled,
           resPlugin.supportsMethod("getLyric"),
           let resFound = await fetchLyricDirect(platform: resolver, song: song, platformKey: sourceKey),
           resFound.hasDisplayableLines {
            lyricCache[song.key] = resFound
            return resFound
        }

        // 3. Alternative resolver plugin
        if let altName = own?.meta.alternative,
           altName != song.platform,
           let alt = manager.installedPlugin(for: altName),
           alt.enabled,
           alt.supportsMethod("getLyric"),
           let altFound = await fetchLyricDirect(platform: altName, song: song, platformKey: sourceKey),
           altFound.hasDisplayableLines {
            lyricCache[song.key] = altFound
            return altFound
        }

        // 4. Cross-source smart auto-completion
        if autoComplete, !isPrivateOrDirectTrack(song), !song.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            if let cross = await fetchCrossSourceLyric(for: song, sourceKey: sourceKey), cross.hasDisplayableLines {
                lyricCache[song.key] = cross
                return cross
            }
        }

        return nil
    }

    func chooseLyric(for song: MusicItem, from match: MusicItem) async -> LyricSource? {
        let found: LyricSource?
        if let cached = lyricCache[match.key], cached.hasDisplayableLines {
            found = cached
        } else {
            let own = manager.installedPlugin(for: match.platform)
            let key = inferMusicPlatformKey(song: match, plugin: own)
            found = await fetchLyricDirect(platform: match.platform, song: match, platformKey: key)
        }
        guard let valid = found, valid.hasDisplayableLines else { return nil }
        chosenLyrics[song.key] = valid
        lyricCache[song.key] = valid
        saveChosenLyrics()
        return valid
    }

    // MARK: - Music Comments

    func supportsComments(platform: String) -> Bool {
        guard let plugin = manager.installedPlugin(for: platform) else { return false }
        return plugin.enabled && plugin.supportsMethod("getMusicComments")
    }

    func fetchMusicComments(song: MusicItem, page: Int) async throws -> PluginPage<MusicComment> {
        guard let host = manager.host(for: song.platform) else {
            throw PluginCallError.unavailable
        }
        guard let reply = try await host.call(method: "getMusicComments", args: [.object(song.raw), .number(Double(page))]),
              let root = reply.objectValue else {
            throw PluginCallError.empty
        }
        let items = root.array("data").enumerated().compactMap { idx, el in
            parseComment(el, fallbackId: "\(page)-\(idx)", depth: 0)
        }
        return PluginPage(items: items, isEnd: root.isEndFlag)
    }

    private func parseComment(_ element: JSONValue, fallbackId: String, depth: Int) -> MusicComment? {
        guard let raw = element.objectValue,
              let text = raw.nonEmptyText("comment") else { return nil }
        let replies: [MusicComment]
        if depth >= Self.maxCommentDepth {
            replies = []
        } else {
            replies = raw.array("replies").enumerated().compactMap { idx, child in
                parseComment(child, fallbackId: "\(fallbackId)-r\(idx)", depth: depth + 1)
            }
        }
        return MusicComment(
            id: raw.nonEmptyText("id") ?? fallbackId,
            nickName: raw.text("nickName") ?? "",
            avatar: raw.nonEmptyText("avatar"),
            comment: text,
            like: raw["like"]?.int64Value,
            createAt: raw["createAt"]?.int64Value,
            location: raw.nonEmptyText("location"),
            replies: replies
        )
    }

    // MARK: - Cache Helpers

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

    private func fetchCrossSourceLyric(for song: MusicItem, sourceKey: String?) async -> LyricSource? {
        let searchers = manager.enabledCatalogPlugins.filter { plugin in
            plugin.platform != song.platform &&
            plugin.supportsMethod("getLyric") &&
            plugin.supportsSearch(.music)
        }.sorted { a, b in
            let aMatch = sourceKey != nil && a.matchesPlatformKey(sourceKey!)
            let bMatch = sourceKey != nil && b.matchesPlatformKey(sourceKey!)
            if aMatch != bMatch { return aMatch }
            return false
        }.prefix(Self.maxCrossPlugins)

        guard !searchers.isEmpty else { return nil }
        let firstArtist = splitMusicArtists(song.artist).first ?? ""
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
                let score = scoreTrackMatch(target: song, candidate: cand)
                if score >= Self.crossMatchThreshold {
                    scoredCandidates.append((cand, score))
                }
            }
        }

        for (cand, _) in scoredCandidates.sorted(by: { $0.1 > $1.1 }).prefix(3) {
            if Task.isCancelled { return nil }
            if let found = await fetchLyricDirect(platform: cand.platform, song: cand, platformKey: nil), found.hasDisplayableLines {
                return found
            }
        }
        return nil
    }

    private func fetchLyricDirect(platform: String, song: MusicItem, platformKey: String?) async -> LyricSource? {
        guard let plugin = manager.installedPlugin(for: platform), plugin.enabled,
              let host = manager.host(for: platform) else {
            return await fallbackEmbeddedLyric(song)
        }
        var args: [JSONValue] = [.object(song.raw)]
        if plugin.protocolType == .lx, let key = platformKey {
            let exactKey = plugin.info.resolverSources.keys.first {
                normalizePlatformKey($0) == key || $0.caseInsensitiveCompare(key) == .orderedSame
            } ?? key
            args.append(.string(exactKey))
        }
        let reply = try? await host.call(method: "getLyric", args: args)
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
