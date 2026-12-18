import Combine
import Foundation
import SwiftUI

enum AppThemeMode: String, CaseIterable, Identifiable, Codable {
    case system
    case light
    case dark

    var id: String { rawValue }

    var colorScheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }

    var localizedTitle: String {
        switch self {
        case .system: return NSLocalizedString("settings.theme.system", comment: "")
        case .light: return NSLocalizedString("settings.theme.light", comment: "")
        case .dark: return NSLocalizedString("settings.theme.dark", comment: "")
        }
    }
}

enum AppStartupTab: String, CaseIterable, Identifiable, Codable {
    case listen
    case music
    case library

    var id: String { rawValue }

    var localizedTitle: String {
        switch self {
        case .listen: return NSLocalizedString("tab.listen", comment: "")
        case .music: return NSLocalizedString("tab.music", comment: "")
        case .library: return NSLocalizedString("tab.library", comment: "")
        }
    }
}

struct SettingsBackupPayload: Codable {
    let themeMode: AppThemeMode
    let startupTab: AppStartupTab
    let defaultAudiobookSpeed: Float
    let defaultIntroSkipSeconds: Int
    let defaultOutroSkipSeconds: Int
    let defaultMusicQuality: String
    let autoCompleteLyrics: Bool
}

@MainActor
final class AppSettingsStore: ObservableObject {
    private let defaults = UserDefaults.standard

    @Published var themeMode: AppThemeMode {
        didSet { defaults.set(themeMode.rawValue, forKey: "settings.themeMode") }
    }
    @Published var startupTab: AppStartupTab {
        didSet { defaults.set(startupTab.rawValue, forKey: "settings.startupTab") }
    }
    @Published var defaultAudiobookSpeed: Float {
        didSet { defaults.set(defaultAudiobookSpeed, forKey: "settings.defaultAudiobookSpeed") }
    }
    @Published var defaultIntroSkipSeconds: Int {
        didSet { defaults.set(defaultIntroSkipSeconds, forKey: "settings.defaultIntroSkipSeconds") }
    }
    @Published var defaultOutroSkipSeconds: Int {
        didSet { defaults.set(defaultOutroSkipSeconds, forKey: "settings.defaultOutroSkipSeconds") }
    }
    @Published var defaultMusicQuality: String {
        didSet { defaults.set(defaultMusicQuality, forKey: "settings.defaultMusicQuality") }
    }
    @Published var autoCompleteLyrics: Bool {
        didSet { defaults.set(autoCompleteLyrics, forKey: "settings.autoCompleteLyrics") }
    }

    init() {
        self.themeMode = defaults.string(forKey: "settings.themeMode").flatMap(AppThemeMode.init(rawValue:)) ?? .system
        self.startupTab = defaults.string(forKey: "settings.startupTab").flatMap(AppStartupTab.init(rawValue:)) ?? .listen
        let storedSpeed = defaults.float(forKey: "settings.defaultAudiobookSpeed")
        self.defaultAudiobookSpeed = storedSpeed > 0 ? storedSpeed : 1.0
        self.defaultIntroSkipSeconds = defaults.integer(forKey: "settings.defaultIntroSkipSeconds")
        self.defaultOutroSkipSeconds = defaults.integer(forKey: "settings.defaultOutroSkipSeconds")
        self.defaultMusicQuality = defaults.string(forKey: "settings.defaultMusicQuality") ?? "standard"
        if defaults.object(forKey: "settings.autoCompleteLyrics") == nil {
            self.autoCompleteLyrics = true
        } else {
            self.autoCompleteLyrics = defaults.bool(forKey: "settings.autoCompleteLyrics")
        }
    }

    func snapshot() -> SettingsBackupPayload {
        SettingsBackupPayload(
            themeMode: themeMode,
            startupTab: startupTab,
            defaultAudiobookSpeed: defaultAudiobookSpeed,
            defaultIntroSkipSeconds: defaultIntroSkipSeconds,
            defaultOutroSkipSeconds: defaultOutroSkipSeconds,
            defaultMusicQuality: defaultMusicQuality,
            autoCompleteLyrics: autoCompleteLyrics
        )
    }

    func restore(from payload: SettingsBackupPayload) {
        themeMode = payload.themeMode
        startupTab = payload.startupTab
        defaultAudiobookSpeed = payload.defaultAudiobookSpeed
        defaultIntroSkipSeconds = payload.defaultIntroSkipSeconds
        defaultOutroSkipSeconds = payload.defaultOutroSkipSeconds
        defaultMusicQuality = payload.defaultMusicQuality
        autoCompleteLyrics = payload.autoCompleteLyrics
    }
}
