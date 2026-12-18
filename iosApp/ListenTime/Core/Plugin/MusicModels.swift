import Foundation

// MARK: - Strongly-typed JSON value preserving arbitrary MusicFree plugin fields

enum JSONValue: Codable, Equatable, Hashable {
    case string(String)
    case number(Double)
    case bool(Bool)
    case array([JSONValue])
    case object([String: JSONValue])
    case null

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if container.decodeNil() {
            self = .null
        } else if let b = try? container.decode(Bool.self) {
            self = .bool(b)
        } else if let n = try? container.decode(Double.self) {
            self = .number(n)
        } else if let s = try? container.decode(String.self) {
            self = .string(s)
        } else if let arr = try? container.decode([JSONValue].self) {
            self = .array(arr)
        } else if let obj = try? container.decode([String: JSONValue].self) {
            self = .object(obj)
        } else {
            self = .null
        }
    }

    func encode(to encoder: Encoder) throws {
        var container = encoder.singleValueContainer()
        switch self {
        case .string(let s): try container.encode(s)
        case .number(let n): try container.encode(n)
        case .bool(let b): try container.encode(b)
        case .array(let a): try container.encode(a)
        case .object(let o): try container.encode(o)
        case .null: try container.encodeNil()
        }
    }

    static func fromAny(_ any: Any?) -> JSONValue {
        guard let any else { return .null }
        if any is NSNull { return .null }
        if let s = any as? String { return .string(s) }
        if let num = any as? NSNumber {
            if CFGetTypeID(num) == CFBooleanGetTypeID() {
                return .bool(num.boolValue)
            }
            return .number(num.doubleValue)
        }
        if let b = any as? Bool { return .bool(b) }
        if let arr = any as? [Any] { return .array(arr.map(fromAny)) }
        if let dict = any as? [String: Any] {
            var out: [String: JSONValue] = [:]
            out.reserveCapacity(dict.count)
            for (k, v) in dict {
                out[k] = fromAny(v)
            }
            return .object(out)
        }
        return .null
    }

    func toAny() -> Any {
        switch self {
        case .string(let s): return s
        case .number(let n): return n
        case .bool(let b): return b
        case .array(let a): return a.map { $0.toAny() }
        case .object(let o):
            var out: [String: Any] = [:]
            out.reserveCapacity(o.count)
            for (k, v) in o {
                out[k] = v.toAny()
            }
            return out
        case .null: return NSNull()
        }
    }

    var stringValue: String? {
        switch self {
        case .string(let s): return s
        case .number(let n):
            if n.isFinite && n.rounded() == n && abs(n) < 9e15 {
                return String(Int64(n))
            }
            return String(n)
        default:
            return nil
        }
    }

    var strictString: String? {
        if case .string(let s) = self { return s }
        return nil
    }

    var doubleValue: Double? {
        switch self {
        case .number(let n): return n.isFinite ? n : nil
        case .string(let s): return Double(s)
        default: return nil
        }
    }

    var intValue: Int? {
        doubleValue.map { Int($0) }
    }

    var int64Value: Int64? {
        doubleValue.map { Int64($0) }
    }

    var boolValue: Bool? {
        switch self {
        case .bool(let b): return b
        case .string(let s):
            if s.lowercased() == "true" { return true }
            if s.lowercased() == "false" { return false }
            return nil
        default: return nil
        }
    }

    var arrayValue: [JSONValue]? {
        if case .array(let a) = self { return a }
        return nil
    }

    var objectValue: [String: JSONValue]? {
        if case .object(let o) = self { return o }
        return nil
    }
}

extension Dictionary where Key == String, Value == JSONValue {
    func text(_ key: String) -> String? {
        self[key]?.stringValue
    }

    func nonEmptyText(_ key: String) -> String? {
        guard let value = self[key]?.stringValue, !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return nil
        }
        return value
    }

    func number(_ key: String) -> Double? {
        self[key]?.doubleValue
    }

    func array(_ key: String) -> [JSONValue] {
        self[key]?.arrayValue ?? []
    }

    func object(_ key: String) -> [String: JSONValue]? {
        self[key]?.objectValue
    }

    func withPlatform(_ platform: String) -> [String: JSONValue] {
        var copy = self
        copy["platform"] = .string(platform)
        return copy
    }

    var isEndFlag: Bool {
        self["isEnd"]?.boolValue != false
    }
}

// MARK: - Plugin Metadata & Install Models

let reportedMusicFreeVersion = "0.6.2"

enum PluginErrorReason: String, Codable, Equatable {
    case cannotParse = "cannot_parse"
    case versionNotMatch = "version_not_match"
}

struct PluginVariable: Codable, Equatable, Hashable, Identifiable {
    let key: String
    let name: String?
    let hint: String?

    var id: String { key }
}

struct PluginInfo: Codable, Equatable {
    let platform: String
    let version: String?
    let appVersion: String?
    let author: String?
    let description: String?
    let srcUrl: String?
    let methods: [String]
    let variables: [PluginVariable]
    let declared: [String: JSONValue]
    let hash: String
    let error: PluginErrorReason?
    let message: String?

    var usable: Bool {
        error == nil && !platform.isEmpty
    }

    var methodSet: Set<String> {
        Set(methods)
    }

    var supportedSearchTypes: [MusicSearchType] {
        guard methodSet.contains("search") else { return [] }
        let declaredKeys = declared["supportedSearchType"]?.arrayValue?.compactMap { $0.strictString } ?? []
        if declaredKeys.isEmpty {
            return MusicSearchType.allCases
        }
        return declaredKeys.compactMap(MusicSearchType.init(rawValue:))
    }

    var cacheControl: String {
        declared["cacheControl"]?.strictString ?? "no-cache"
    }
}

struct PluginMeta: Codable, Equatable {
    var order: Int = 0
    var disabled: Bool = false
    var variables: [String: String] = [:]
    var alternative: String? = nil
}

struct InstalledPlugin: Identifiable, Equatable {
    let file: String
    let info: PluginInfo
    let meta: PluginMeta

    var id: String { info.platform }
    var platform: String { info.platform }
    var enabled: Bool { !meta.disabled && info.usable }

    func supportsMethod(_ method: String) -> Bool {
        info.methodSet.contains(method)
    }

    func supportsSearch(_ type: MusicSearchType) -> Bool {
        guard enabled && supportsMethod("search") else { return false }
        let declaredKeys = info.declared["supportedSearchType"]?.arrayValue?.compactMap { $0.strictString } ?? []
        return declaredKeys.isEmpty || declaredKeys.contains(type.rawValue)
    }
}

struct PluginSubscription: Codable, Identifiable, Equatable, Hashable {
    var name: String
    var url: String

    var id: String { url }
}

enum InstallFailure: Equatable {
    case cannotParse
    case lowerVersion
    case badLink
    case network
    case unknown
}

enum InstallResult: Equatable {
    case installed(platform: String, version: String?)
    case alreadyInstalled(platform: String, version: String?)
    case failed(reason: InstallFailure, source: String)
}

struct InstallProgressState: Equatable {
    let done: Int
    let total: Int
    let current: String?
}

// MARK: - MusicFree Domain Models

enum MusicSearchType: String, CaseIterable, Identifiable {
    case music
    case album
    case artist
    case sheet
    case lyric

    var id: String { rawValue }
}

struct MusicItem: Identifiable, Equatable, Hashable {
    let platform: String
    let id: String
    let title: String
    let artist: String
    let album: String
    let artwork: String?
    let durationSeconds: Double
    let raw: [String: JSONValue]

    var key: String { "mf:\(platform):\(id)" }

    func qualityUrl(_ quality: String) -> String? {
        raw.object("qualities")?.object(quality)?.nonEmptyText("url")
    }

    static func from(raw: [String: JSONValue], platform: String) -> MusicItem? {
        guard let id = raw.nonEmptyText("id") else { return nil }
        let fixed = raw.withPlatform(platform)
        return MusicItem(
            platform: platform,
            id: id,
            title: raw.text("title") ?? "",
            artist: raw.text("artist") ?? "",
            album: raw.text("album") ?? "",
            artwork: raw.nonEmptyText("artwork"),
            durationSeconds: raw.number("duration") ?? 0,
            raw: fixed
        )
    }
}

struct MusicSheet: Identifiable, Equatable, Hashable {
    let platform: String
    let id: String
    let title: String
    let artist: String
    let coverUrl: String?
    let description: String
    let worksNum: Int?
    let playCount: Int64?
    let raw: [String: JSONValue]

    var key: String { "mf-sheet:\(platform):\(id)" }

    static func from(raw: [String: JSONValue], platform: String) -> MusicSheet? {
        guard let id = raw.nonEmptyText("id") else { return nil }
        return MusicSheet(
            platform: platform,
            id: id,
            title: raw.text("title") ?? "",
            artist: raw.text("artist") ?? "",
            coverUrl: raw.nonEmptyText("coverImg") ?? raw.nonEmptyText("artwork"),
            description: raw.text("description") ?? "",
            worksNum: raw.number("worksNum").map { Int($0) },
            playCount: raw.number("playCount").map { Int64($0) },
            raw: raw.withPlatform(platform)
        )
    }
}

struct MusicAlbum: Identifiable, Equatable, Hashable {
    let platform: String
    let id: String
    let title: String
    let artist: String
    let artwork: String?
    let date: String
    let description: String
    let worksNum: Int?
    let raw: [String: JSONValue]

    var key: String { "mf-album:\(platform):\(id)" }

    static func from(raw: [String: JSONValue], platform: String) -> MusicAlbum? {
        guard let id = raw.nonEmptyText("id") else { return nil }
        return MusicAlbum(
            platform: platform,
            id: id,
            title: raw.text("title") ?? "",
            artist: raw.text("artist") ?? "",
            artwork: raw.nonEmptyText("artwork"),
            date: raw.text("date") ?? "",
            description: raw.text("description") ?? "",
            worksNum: raw.number("worksNum").map { Int($0) },
            raw: raw.withPlatform(platform)
        )
    }
}

struct MusicArtist: Identifiable, Equatable, Hashable {
    let platform: String
    let id: String
    let name: String
    let avatar: String?
    let fans: Int64?
    let description: String
    let worksNum: Int?
    let raw: [String: JSONValue]

    var key: String { "mf-artist:\(platform):\(id)" }

    static func from(raw: [String: JSONValue], platform: String) -> MusicArtist? {
        guard let id = raw.nonEmptyText("id") else { return nil }
        return MusicArtist(
            platform: platform,
            id: id,
            name: raw.text("name") ?? "",
            avatar: raw.nonEmptyText("avatar"),
            fans: raw.number("fans").map { Int64($0) },
            description: raw.text("description") ?? "",
            worksNum: raw.number("worksNum").map { Int($0) },
            raw: raw.withPlatform(platform)
        )
    }
}

struct SheetTag: Identifiable, Equatable, Hashable {
    let id: String
    let title: String
    let raw: [String: JSONValue]
}

struct SheetTagGroup: Identifiable, Equatable {
    let id: String
    let title: String
    let tags: [SheetTag]
}

struct SheetTags: Equatable {
    let pinned: [SheetTag]
    let groups: [SheetTagGroup]

    var isEmpty: Bool { pinned.isEmpty && groups.isEmpty }
}

struct SheetGroup: Identifiable, Equatable {
    let id: String
    let title: String
    let sheets: [MusicSheet]
}

struct PluginPage<T> {
    let items: [T]
    let isEnd: Bool

    static var end: PluginPage<T> { PluginPage(items: [], isEnd: true) }
}

struct SongListPage<T> {
    let item: T
    let songs: PluginPage<MusicItem>
}

struct ResolvedMediaSource: Codable, Equatable {
    let url: String
    let headers: [String: String]
    let quality: String
}

struct LyricSource: Equatable {
    let rawLrc: String?
    let translation: String?

    var isEmpty: Bool {
        (rawLrc ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
        (translation ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
}

struct LyricLine: Identifiable, Equatable {
    let id: Int
    let timeSeconds: Double
    let text: String
}

/// Parses standard LRC lyrics (multiple timestamps per line, `[offset:]`, and plain-text fallback).
func parseLrc(_ text: String?) -> [LyricLine] {
    guard let text, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return [] }
    let rows = text.components(separatedBy: .newlines)

    let offsetRegex = try? NSRegularExpression(pattern: #"\[offset:\s*([+-]?\d+)\s*\]"#, options: [.caseInsensitive])
    let timeRegex = try? NSRegularExpression(pattern: #"\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]"#)
    let metaRegex = try? NSRegularExpression(pattern: #"^\[[a-zA-Z#]+:.*\]$"#)

    var offsetMs: Double = 0
    if let offsetRegex {
        for row in rows {
            let range = NSRange(row.startIndex..., in: row)
            if let match = offsetRegex.firstMatch(in: row, range: range),
               let r1 = Range(match.range(at: 1), in: row),
               let val = Double(row[r1]) {
                offsetMs = val
                break
            }
        }
    }

    var parsed: [(Double, String)] = []
    var plainRows: [String] = []

    for row in rows {
        let trimmed = row.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty { continue }
        let fullRange = NSRange(row.startIndex..., in: row)
        let matches = timeRegex?.matches(in: row, range: fullRange) ?? []
        if matches.isEmpty {
            let metaRange = NSRange(trimmed.startIndex..., in: trimmed)
            if metaRegex?.firstMatch(in: trimmed, range: metaRange) == nil {
                plainRows.append(trimmed)
            }
            continue
        }
        guard let lastMatch = matches.last, let lastRange = Range(lastMatch.range, in: row) else { continue }
        let lyricText = String(row[lastRange.upperBound...]).trimmingCharacters(in: .whitespacesAndNewlines)
        for match in matches {
            guard let mRange = Range(match.range(at: 1), in: row),
                  let sRange = Range(match.range(at: 2), in: row),
                  let minutes = Double(row[mRange]),
                  let seconds = Double(row[sRange]) else { continue }
            var millis: Double = 0
            if match.range(at: 3).location != NSNotFound, let fRange = Range(match.range(at: 3), in: row) {
                let frac = String(row[fRange])
                if frac.count == 1, let v = Double(frac) { millis = v * 100 }
                else if frac.count == 2, let v = Double(frac) { millis = v * 10 }
                else if let v = Double(frac.prefix(3)) { millis = v }
            }
            let totalMs = max(0, minutes * 60_000 + seconds * 1_000 + millis - offsetMs)
            parsed.append((totalMs / 1000.0, lyricText))
        }
    }

    if parsed.isEmpty && !plainRows.isEmpty {
        return plainRows.enumerated().map { idx, line in
            LyricLine(id: idx, timeSeconds: 0, text: line)
        }
    }

    return parsed
        .sorted { $0.0 < $1.0 }
        .enumerated()
        .map { idx, entry in
            LyricLine(id: idx, timeSeconds: entry.0, text: entry.1)
        }
}
