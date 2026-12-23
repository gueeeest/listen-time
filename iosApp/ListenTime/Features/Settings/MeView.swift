import SwiftUI
import UniformTypeIdentifiers
import ListenTimeCore

struct MeView: View {
    @EnvironmentObject private var env: AppEnvironment

    var body: some View {
        MeHostView(
            settings: env.settings,
            pluginManager: env.pluginManager,
            library: env.libraryStore
        )
        .navigationTitle(NSLocalizedString("tab.me", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            Task { await env.bootstrapIfNeeded() }
        }
    }
}

private struct MeHostView: View {
    @EnvironmentObject private var env: AppEnvironment
    @ObservedObject var settings: AppSettingsStore
    @ObservedObject var pluginManager: PluginManager
    @ObservedObject var library: UserLibraryStore

    private var accountSummary: String {
        let snapshot = env.accountsSnapshot
        if snapshot.isLoading {
            return NSLocalizedString("common.loading", comment: "")
        }
        if snapshot.isUnavailable {
            return NSLocalizedString("account.unavailable", comment: "")
        }
        if let primary = snapshot.accounts.first(where: { $0.primary }) ?? snapshot.accounts.first {
            if primary.expired {
                return NSLocalizedString("account.expired", comment: "")
            }
            return "UID \(primary.uid)"
        }
        return NSLocalizedString("settings.signed_out", comment: "")
    }

    private var musicSummary: String {
        let count = pluginManager.enabledPlugins.count
        if count == 0 {
            return NSLocalizedString("settings.plugins.none", comment: "")
        }
        return String(format: NSLocalizedString("settings.plugins.count", comment: ""), count)
    }

    private var appVersionLabel: String {
        let short = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.3.1"
        let build = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "20"
        return "v\(short) (\(build))"
    }

    var body: some View {
        List {
            Section(NSLocalizedString("settings.section.content", comment: "")) {
                NavigationLink {
                    ListenSettingsView(settings: settings, library: library)
                } label: {
                    settingsRow(
                        icon: "headphones",
                        tint: .green,
                        title: NSLocalizedString("settings.listen.title", comment: ""),
                        subtitle: accountSummary
                    )
                }

                NavigationLink {
                    MusicSettingsView(settings: settings, pluginManager: pluginManager)
                } label: {
                    settingsRow(
                        icon: "music.note",
                        tint: .purple,
                        title: NSLocalizedString("settings.music.title", comment: ""),
                        subtitle: musicSummary
                    )
                }
            }

            Section(NSLocalizedString("settings.section.general", comment: "")) {
                NavigationLink {
                    AppearanceSettingsView(settings: settings)
                } label: {
                    settingsRow(
                        icon: "paintbrush",
                        tint: .orange,
                        title: NSLocalizedString("settings.appearance.title", comment: ""),
                        subtitle: settings.themeMode.localizedTitle
                    )
                }

                Picker(selection: $settings.startupTab) {
                    ForEach(AppStartupTab.allCases) { tab in
                        Text(tab.localizedTitle).tag(tab)
                    }
                } label: {
                    Label(NSLocalizedString("settings.startup_tab", comment: ""), systemImage: "house")
                }

                Button {
                    if let url = URL(string: UIApplication.openSettingsURLString) {
                        UIApplication.shared.open(url)
                    }
                } label: {
                    HStack {
                        Label(NSLocalizedString("settings.language", comment: ""), systemImage: "globe")
                            .foregroundColor(.primary)
                        Spacer()
                        Text(NSLocalizedString("settings.language.system_hint", comment: ""))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Image(systemName: "arrow.up.right.square")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }

            Section(NSLocalizedString("settings.section.data", comment: "")) {
                NavigationLink {
                    BackupSettingsView(settings: settings, pluginManager: pluginManager, library: library)
                } label: {
                    settingsRow(
                        icon: "externaldrive.badge.icloud",
                        tint: .blue,
                        title: NSLocalizedString("settings.backup.title", comment: ""),
                        subtitle: NSLocalizedString("settings.backup.subtitle", comment: "")
                    )
                }

                NavigationLink {
                    AboutSettingsView(versionLabel: appVersionLabel)
                } label: {
                    HStack {
                        Label(NSLocalizedString("settings.about.title", comment: ""), systemImage: "info.circle")
                        Spacer()
                        Text(appVersionLabel)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .safeAreaInset(edge: .bottom) {
            Color.clear.frame(height: 80)
        }
    }

    private func settingsRow(icon: String, tint: Color, title: String, subtitle: String) -> some View {
        HStack(spacing: 12) {
            Image(systemName: icon)
                .font(.subheadline.weight(.semibold))
                .foregroundColor(tint)
                .frame(width: 30, height: 30)
                .background(tint.opacity(0.14))
                .clipShape(RoundedRectangle(cornerRadius: 8))

            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.body)
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .padding(.vertical, 2)
    }
}

// MARK: - Listen Settings (听书设置)

private struct ListenSettingsView: View {
    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var player: AudioPlaybackEngine
    @ObservedObject var settings: AppSettingsStore
    @ObservedObject var library: UserLibraryStore
    @State private var confirmClearHistory = false

    private let speedPresets: [Float] = [0.75, 1.0, 1.25, 1.5, 1.75, 2.0, 2.5, 3.0]

    var body: some View {
        List {
            Section(NSLocalizedString("settings.listen.account_section", comment: "")) {
                NavigationLink {
                    AccountView()
                } label: {
                    HStack {
                        Label(NSLocalizedString("settings.ximalaya_account", comment: ""), systemImage: "person.crop.circle")
                        Spacer()
                        Text("\(env.accountsSnapshot.accounts.count)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }

            Section(NSLocalizedString("settings.listen.playback_section", comment: "")) {
                Picker(NSLocalizedString("settings.listen.default_speed", comment: ""), selection: $settings.defaultAudiobookSpeed) {
                    ForEach(speedPresets, id: \.self) { speed in
                        Text(String(format: "%.2gx", speed)).tag(speed)
                    }
                }
                .onChange(of: settings.defaultAudiobookSpeed) { newSpeed in
                    player.setRate(newSpeed)
                }

                Stepper(
                    String(format: NSLocalizedString("settings.listen.skip_intro", comment: ""), settings.defaultIntroSkipSeconds),
                    value: $settings.defaultIntroSkipSeconds,
                    in: 0...180,
                    step: 5
                )

                Stepper(
                    String(format: NSLocalizedString("settings.listen.skip_outro", comment: ""), settings.defaultOutroSkipSeconds),
                    value: $settings.defaultOutroSkipSeconds,
                    in: 0...180,
                    step: 5
                )
            }

            Section(NSLocalizedString("settings.storage_section", comment: "")) {
                Button(role: .destructive) {
                    confirmClearHistory = true
                } label: {
                    HStack {
                        Label(NSLocalizedString("library.recent.clear", comment: ""), systemImage: "trash")
                        Spacer()
                        Text("\(library.history.count)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                .disabled(library.history.isEmpty)
            }
        }
        .listStyle(.insetGrouped)
        .safeAreaInset(edge: .bottom) { Color.clear.frame(height: 80) }
        .navigationTitle(NSLocalizedString("settings.listen.title", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .alert(NSLocalizedString("library.recent.clear_confirm", comment: ""), isPresented: $confirmClearHistory) {
            Button(NSLocalizedString("common.cancel", comment: ""), role: .cancel) {}
            Button(NSLocalizedString("common.confirm", comment: ""), role: .destructive) {
                library.clearHistory()
            }
        }
    }
}

// MARK: - Music Settings (音乐设置)

private struct MusicSettingsView: View {
    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var player: AudioPlaybackEngine
    @ObservedObject var settings: AppSettingsStore
    @ObservedObject var pluginManager: PluginManager
    @State private var cacheClearedNotice = false

    private let qualities: [(String, String)] = [
        ("low", NSLocalizedString("music.quality.low", comment: "")),
        ("standard", NSLocalizedString("music.quality.standard", comment: "")),
        ("high", NSLocalizedString("music.quality.high", comment: "")),
        ("super", NSLocalizedString("music.quality.super", comment: "")),
    ]

    var body: some View {
        List {
            Section(NSLocalizedString("plugins.title", comment: "")) {
                NavigationLink {
                    PluginsView()
                } label: {
                    HStack {
                        Label(NSLocalizedString("plugins.manage", comment: ""), systemImage: "puzzlepiece.extension")
                        Spacer()
                        Text("\(pluginManager.enabledPlugins.count)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }

            Section(NSLocalizedString("settings.music.playback_section", comment: "")) {
                Picker(NSLocalizedString("settings.music.default_quality", comment: ""), selection: $settings.defaultMusicQuality) {
                    ForEach(qualities, id: \.0) { code, label in
                        Text(label).tag(code)
                    }
                }
                .onChange(of: settings.defaultMusicQuality) { newQuality in
                    player.setMusicQuality(newQuality)
                }

                Toggle(isOn: $settings.autoCompleteLyrics) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(NSLocalizedString("settings.music.auto_lyrics", comment: ""))
                        Text(NSLocalizedString("settings.music.auto_lyrics_hint", comment: ""))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }

            Section(NSLocalizedString("settings.storage_section", comment: "")) {
                Button(role: .destructive) {
                    env.musicCatalog.clearCaches()
                    cacheClearedNotice = true
                } label: {
                    HStack {
                        Label(NSLocalizedString("settings.music.clear_cache", comment: ""), systemImage: "trash")
                        Spacer()
                        Text("\(env.musicCatalog.cachedMediaCount())")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }

                Button(role: .destructive) {
                    env.musicCatalog.clearChosenLyrics()
                    cacheClearedNotice = true
                } label: {
                    Label(NSLocalizedString("settings.music.clear_chosen_lyrics", comment: ""), systemImage: "quote.bubble")
                }

                if cacheClearedNotice {
                    Text(NSLocalizedString("settings.cache_cleared", comment: ""))
                        .font(.caption)
                        .foregroundStyle(.green)
                }
            }
        }
        .listStyle(.insetGrouped)
        .safeAreaInset(edge: .bottom) { Color.clear.frame(height: 80) }
        .navigationTitle(NSLocalizedString("settings.music.title", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - Appearance Settings (外观设置)

private struct AppearanceSettingsView: View {
    @ObservedObject var settings: AppSettingsStore

    var body: some View {
        List {
            Section(NSLocalizedString("settings.theme.section", comment: "")) {
                ForEach(AppThemeMode.allCases) { mode in
                    Button {
                        settings.themeMode = mode
                    } label: {
                        HStack {
                            Text(mode.localizedTitle)
                                .foregroundColor(.primary)
                            Spacer()
                            if settings.themeMode == mode {
                                Image(systemName: "checkmark")
                                    .foregroundColor(.accentColor)
                            }
                        }
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .safeAreaInset(edge: .bottom) { Color.clear.frame(height: 80) }
        .navigationTitle(NSLocalizedString("settings.appearance.title", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - Backup & Restore (备份与恢复)

private struct BackupJSONDocument: FileDocument {
    static var readableContentTypes: [UTType] { [.json] }
    var data: Data

    init(data: Data) {
        self.data = data
    }

    init(configuration: ReadConfiguration) throws {
        self.data = configuration.file.regularFileContents ?? Data()
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: data)
    }
}

private struct BackupSettingsView: View {
    @ObservedObject var settings: AppSettingsStore
    @ObservedObject var pluginManager: PluginManager
    @ObservedObject var library: UserLibraryStore

    @State private var exportDocument: BackupJSONDocument?
    @State private var showExporter = false
    @State private var showImporter = false
    @State private var message: String?

    var body: some View {
        List {
            Section(footer: Text(NSLocalizedString("settings.backup.hint", comment: ""))) {
                Button {
                    do {
                        let data = try library.exportBackupJSON(
                            subscriptions: pluginManager.subscriptions,
                            settings: settings.snapshot(),
                            pluginSnapshot: pluginManager.exportPluginSnapshot()
                        )
                        exportDocument = BackupJSONDocument(data: data)
                        showExporter = true
                    } catch {
                        message = error.localizedDescription
                    }
                } label: {
                    Label(NSLocalizedString("settings.backup.export", comment: ""), systemImage: "square.and.arrow.up")
                }

                Button {
                    showImporter = true
                } label: {
                    Label(NSLocalizedString("settings.backup.import", comment: ""), systemImage: "square.and.arrow.down")
                }
            }

            if let message {
                Section {
                    Text(message)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
        }
        .listStyle(.insetGrouped)
        .safeAreaInset(edge: .bottom) { Color.clear.frame(height: 80) }
        .navigationTitle(NSLocalizedString("settings.backup.title", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .fileExporter(
            isPresented: $showExporter,
            document: exportDocument,
            contentType: .json,
            defaultFilename: "listentime-ios-backup.json"
        ) { result in
            switch result {
            case .success:
                message = NSLocalizedString("settings.backup.export_ok", comment: "")
            case .failure(let error):
                message = error.localizedDescription
            }
        }
        .fileImporter(
            isPresented: $showImporter,
            allowedContentTypes: [.json],
            allowsMultipleSelection: false
        ) { result in
            guard case .success(let urls) = result, let url = urls.first else { return }
            let accessed = url.startAccessingSecurityScopedResource()
            defer { if accessed { url.stopAccessingSecurityScopedResource() } }
            Task {
                do {
                    let data = try Data(contentsOf: url)
                    let summary = try await library.importBackupJSON(data, pluginManager: pluginManager, settings: settings)
                    message = String(
                        format: NSLocalizedString("settings.backup.import_ok", comment: ""),
                        summary.liked,
                        summary.sheets,
                        summary.historyCount,
                        summary.subs + summary.scripts
                    )
                } catch {
                    message = error.localizedDescription
                }
            }
        }
    }
}

// MARK: - About (关于)

private struct AboutSettingsView: View {
    let versionLabel: String

    var body: some View {
        List {
            Section {
                HStack(spacing: 14) {
                    Image(systemName: "headphones.circle.fill")
                        .font(.system(size: 40))
                        .foregroundColor(.accentColor)
                    VStack(alignment: .leading, spacing: 3) {
                        Text("Listen Time")
                            .font(.headline)
                        Text(versionLabel)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(.vertical, 4)
            }

            Section(NSLocalizedString("settings.about.links", comment: "")) {
                if let upstream = URL(string: "https://github.com/marckuku/listen-time") {
                    Link(destination: upstream) {
                        Label(NSLocalizedString("settings.about.upstream", comment: ""), systemImage: "link")
                    }
                }
                if let fork = URL(string: "https://github.com/gueeeest/listen-time") {
                    Link(destination: fork) {
                        Label(NSLocalizedString("settings.about.ios_repo", comment: ""), systemImage: "chevron.left.forwardslash.chevron.right")
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .safeAreaInset(edge: .bottom) { Color.clear.frame(height: 80) }
        .navigationTitle(NSLocalizedString("settings.about.title", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
    }
}
