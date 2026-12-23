import SwiftUI
import UniformTypeIdentifiers

struct PluginsView: View {
    @EnvironmentObject private var env: AppEnvironment

    var body: some View {
        PluginsHostView(manager: env.pluginManager)
            .navigationTitle(NSLocalizedString("plugins.title", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                Task { await env.pluginManager.startIfNeeded() }
            }
    }
}

private struct PluginsHostView: View {
    @ObservedObject var manager: PluginManager

    @State private var showImportUrlSheet = false
    @State private var showSubscriptionsSheet = false
    @State private var showFileImporter = false
    @State private var editingVariablesPlugin: InstalledPlugin?
    @State private var editingAlternativePlugin: InstalledPlugin?
    @State private var statusBanner: String?

    var body: some View {
        List {
            if let progress = manager.installProgress {
                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            ProgressView()
                            Text(progressText(progress))
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                        if progress.total > 0 {
                            ProgressView(value: Double(progress.done), total: Double(progress.total))
                        }
                    }
                    .padding(.vertical, 4)
                }
            }

            if let statusBanner {
                Section {
                    HStack {
                        Text(statusBanner)
                            .font(.footnote)
                        Spacer()
                        Button {
                            self.statusBanner = nil
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            Section {
                Button {
                    showImportUrlSheet = true
                } label: {
                    Label(NSLocalizedString("plugins.import_url", comment: ""), systemImage: "link.badge.plus")
                }

                Button {
                    showFileImporter = true
                } label: {
                    Label(NSLocalizedString("plugins.import_file", comment: ""), systemImage: "doc.badge.plus")
                }

                Button {
                    showSubscriptionsSheet = true
                } label: {
                    HStack {
                        Label(NSLocalizedString("plugins.subscriptions", comment: ""), systemImage: "tray.full")
                        Spacer()
                        if !manager.subscriptions.isEmpty {
                            Text("\(manager.subscriptions.count)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                }

                if manager.plugins.contains(where: { $0.info.srcUrl != nil }) {
                    Button {
                        Task {
                            let results = await manager.updateAll()
                            statusBanner = summarize(results)
                        }
                    } label: {
                        Label(NSLocalizedString("plugins.update_all", comment: ""), systemImage: "arrow.triangle.2.circlepath")
                    }
                    .disabled(manager.installProgress != nil)
                }
            }

            if !manager.plugins.isEmpty {
                Section(NSLocalizedString("plugins.routing.section", comment: "")) {
                    let resolvers = manager.enabledResolverPlugins
                    Picker(
                        NSLocalizedString("plugins.routing.default_resolver", comment: ""),
                        selection: Binding(
                            get: { manager.routing.defaultResolver ?? "" },
                            set: { manager.setDefaultResolver($0.isEmpty ? nil : $0) }
                        )
                    ) {
                        Text(NSLocalizedString("plugins.routing.auto", comment: "")).tag("")
                        ForEach(resolvers) { res in
                            Text("\(res.displayName) (\(res.protocolType.badgeLabel))").tag(res.platform)
                        }
                    }

                    Toggle(
                        NSLocalizedString("plugins.routing.cross_fallback", comment: ""),
                        isOn: Binding(
                            get: { manager.routing.crossSourceFallback },
                            set: { manager.setCrossSourceFallback($0) }
                        )
                    )
                }
            }

            Section(NSLocalizedString("plugins.installed", comment: "")) {
                if manager.plugins.isEmpty {
                    Text(NSLocalizedString("plugins.empty_hint", comment: ""))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .padding(.vertical, 6)
                } else {
                    ForEach(manager.plugins) { plugin in
                        pluginRow(plugin)
                    }
                    .onMove { offsets, destination in
                        manager.movePlugins(from: offsets, to: destination)
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .safeAreaInset(edge: .bottom) {
            Color.clear.frame(height: 80)
        }
        .toolbar {
            ToolbarItem(placement: .navigationBarTrailing) {
                EditButton()
            }
        }
        .sheet(isPresented: $showImportUrlSheet) {
            ImportPluginURLSheet(manager: manager) { summary in
                statusBanner = summary
            }
        }
        .sheet(isPresented: $showSubscriptionsSheet) {
            SubscriptionsSheet(manager: manager) { summary in
                statusBanner = summary
            }
        }
        .sheet(item: $editingVariablesPlugin) { plugin in
            PluginVariablesSheet(plugin: plugin, manager: manager)
        }
        .sheet(item: $editingAlternativePlugin) { plugin in
            PluginAlternativeSheet(plugin: plugin, manager: manager)
        }
        .fileImporter(
            isPresented: $showFileImporter,
            allowedContentTypes: [UTType.javaScript, UTType.json, UTType.plainText, UTType.data],
            allowsMultipleSelection: true
        ) { result in
            handleFileImport(result)
        }
    }

    private func pluginRow(_ plugin: InstalledPlugin) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .center, spacing: 10) {
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        Text(plugin.displayName)
                            .font(.headline)
                        Text(plugin.protocolType.badgeLabel)
                            .font(.system(size: 10, weight: .semibold))
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(protocolTint(plugin.protocolType).opacity(0.16))
                            .foregroundColor(protocolTint(plugin.protocolType))
                            .clipShape(Capsule())
                        if plugin.isResolver {
                            Text(NSLocalizedString("plugins.role.resolver", comment: ""))
                                .font(.system(size: 10, weight: .medium))
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(Color.orange.opacity(0.15))
                                .foregroundColor(.orange)
                                .clipShape(Capsule())
                        }
                        if let version = plugin.info.version, !version.isEmpty {
                            Text("v\(version)")
                                .font(.caption2)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(Color.secondary.opacity(0.14))
                                .clipShape(Capsule())
                        }
                        if !plugin.info.usable {
                            Text(NSLocalizedString("plugins.broken", comment: ""))
                                .font(.caption2.bold())
                                .foregroundColor(.red)
                        }
                    }

                    let metaParts = [plugin.info.author, plugin.info.description].compactMap { $0 }.filter { !$0.isEmpty }
                    if !metaParts.isEmpty {
                        Text(metaParts.joined(separator: " · "))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                    }

                    capabilityBadges(for: plugin)
                }

                Spacer(minLength: 4)

                Toggle("", isOn: Binding(
                    get: { !plugin.meta.disabled },
                    set: { enabled in
                        Task { await manager.setEnabled(platform: plugin.platform, enabled: enabled) }
                    }
                ))
                .labelsHidden()
                .disabled(!plugin.info.usable)
            }

            HStack(spacing: 12) {
                if plugin.info.srcUrl != nil {
                    Button(NSLocalizedString("plugins.action.update", comment: "")) {
                        Task {
                            let res = await manager.update(platform: plugin.platform)
                            statusBanner = summarize([res])
                        }
                    }
                    .font(.caption)
                    .buttonStyle(.bordered)
                }

                if !plugin.info.variables.isEmpty {
                    Button(NSLocalizedString("plugins.action.variables", comment: "")) {
                        editingVariablesPlugin = plugin
                    }
                    .font(.caption)
                    .buttonStyle(.bordered)
                }

                Button(plugin.meta.alternative.map {
                    String(format: NSLocalizedString("plugins.action.alt_set", comment: ""), $0)
                } ?? NSLocalizedString("plugins.action.alt", comment: "")) {
                    editingAlternativePlugin = plugin
                }
                .font(.caption)
                .buttonStyle(.bordered)

                Spacer()

                Button(role: .destructive) {
                    Task { await manager.uninstall(platform: plugin.platform) }
                } label: {
                    Image(systemName: "trash")
                        .font(.caption)
                }
                .buttonStyle(.bordered)
            }
        }
        .padding(.vertical, 4)
    }

    private func protocolTint(_ proto: PluginProtocol) -> Color {
        switch proto {
        case .musicFree: return .accentColor
        case .lx: return .teal
        case .ceru: return .purple
        }
    }

    private func capabilityBadges(for plugin: InstalledPlugin) -> some View {
        var tags: [String] = []
        if plugin.supportsMethod("search") { tags.append(NSLocalizedString("plugins.cap.search", comment: "")) }
        if plugin.supportsMethod("getRecommendSheetsByTag") { tags.append(NSLocalizedString("plugins.cap.sheets", comment: "")) }
        if plugin.supportsMethod("getTopLists") { tags.append(NSLocalizedString("plugins.cap.rankings", comment: "")) }
        if plugin.supportsMethod("getLyric") { tags.append(NSLocalizedString("plugins.cap.lyrics", comment: "")) }
        if plugin.supportsMethod("getMusicComments") { tags.append(NSLocalizedString("plugins.cap.comments", comment: "")) }
        if !plugin.info.resolverSources.isEmpty {
            let srcKeys = plugin.info.resolverSources.keys.sorted().joined(separator: "/")
            tags.append(srcKeys)
        }
        return HStack(spacing: 5) {
            ForEach(tags, id: \.self) { tag in
                Text(tag)
                    .font(.system(size: 10, weight: .medium))
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(Color.accentColor.opacity(0.12))
                    .foregroundColor(.accentColor)
                    .clipShape(Capsule())
            }
        }
    }

    private func handleFileImport(_ result: Result<[URL], Error>) {
        guard case .success(let urls) = result else { return }
        Task {
            var loaded: [(name: String, content: String)] = []
            for url in urls {
                let accessed = url.startAccessingSecurityScopedResource()
                defer { if accessed { url.stopAccessingSecurityScopedResource() } }
                if let text = try? String(contentsOf: url, encoding: .utf8) {
                    loaded.append((url.lastPathComponent, text))
                }
            }
            guard !loaded.isEmpty else { return }
            let results = await manager.installLocalFiles(loaded)
            statusBanner = summarize(results)
        }
    }

    private func progressText(_ p: InstallProgressState) -> String {
        if p.total == 0 {
            return NSLocalizedString("plugins.progress.fetching", comment: "")
        }
        if let current = p.current {
            return String(format: NSLocalizedString("plugins.progress.item", comment: ""), p.done + 1, p.total, current)
        }
        return String(format: NSLocalizedString("plugins.progress.done", comment: ""), p.done, p.total)
    }
}

private func summarize(_ results: [InstallResult]) -> String {
    var installed = 0
    var existing = 0
    var failed = 0
    for r in results {
        switch r {
        case .installed: installed += 1
        case .alreadyInstalled: existing += 1
        case .failed: failed += 1
        }
    }
    return String(format: NSLocalizedString("plugins.summary", comment: ""), installed, existing, failed)
}

private struct ImportPluginURLSheet: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var manager: PluginManager
    let onDone: (String) -> Void

    @State private var urlText = ""
    @State private var saveSubscription = true
    @State private var isInstalling = false

    var body: some View {
        CompatNavigationStack {
            Form {
                Section(footer: Text(NSLocalizedString("plugins.import_url.hint", comment: ""))) {
                    TextField("https://example.com/plugins.json", text: $urlText)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)
                }

                if urlText.lowercased().contains(".json") {
                    Section {
                        Toggle(NSLocalizedString("plugins.save_subscription", comment: ""), isOn: $saveSubscription)
                    }
                }

                Section {
                    Button {
                        let trimmed = urlText.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !trimmed.isEmpty else { return }
                        isInstalling = true
                        Task {
                            if saveSubscription && trimmed.lowercased().contains(".json") {
                                manager.addSubscription(name: "", url: trimmed)
                            }
                            let results = await manager.installLink(trimmed)
                            isInstalling = false
                            onDone(summarize(results))
                            dismiss()
                        }
                    } label: {
                        if isInstalling {
                            HStack {
                                Spacer()
                                ProgressView()
                                Spacer()
                            }
                        } else {
                            Text(NSLocalizedString("plugins.import_submit", comment: ""))
                                .frame(maxWidth: .infinity)
                        }
                    }
                    .disabled(urlText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || isInstalling)
                }
            }
            .navigationTitle(NSLocalizedString("plugins.import_url", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(NSLocalizedString("common.cancel", comment: "")) { dismiss() }
                }
            }
        }
    }
}

private struct SubscriptionsSheet: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var manager: PluginManager
    let onDone: (String) -> Void

    @State private var name = ""
    @State private var url = ""
    @State private var isUpdating = false

    var body: some View {
        CompatNavigationStack {
            List {
                Section(NSLocalizedString("plugins.sub.add", comment: "")) {
                    TextField(NSLocalizedString("plugins.sub.name", comment: ""), text: $name)
                    TextField("https://example.com/plugins.json", text: $url)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)
                    Button(NSLocalizedString("plugins.sub.save_and_sync", comment: "")) {
                        let trimmedUrl = url.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !trimmedUrl.isEmpty else { return }
                        manager.addSubscription(name: name, url: trimmedUrl)
                        name = ""
                        url = ""
                        isUpdating = true
                        Task {
                            let res = await manager.installLink(trimmedUrl)
                            isUpdating = false
                            onDone(summarize(res))
                        }
                    }
                    .disabled(url.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || isUpdating)
                }

                Section(NSLocalizedString("plugins.subscriptions", comment: "")) {
                    if manager.subscriptions.isEmpty {
                        Text(NSLocalizedString("common.empty", comment: ""))
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(manager.subscriptions) { sub in
                            VStack(alignment: .leading, spacing: 3) {
                                Text(sub.name).font(.subheadline.weight(.medium))
                                Text(sub.url).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                            }
                        }
                        .onDelete { indices in
                            for idx in indices {
                                manager.removeSubscription(url: manager.subscriptions[idx].url)
                            }
                        }

                        Button {
                            isUpdating = true
                            Task {
                                let res = await manager.updateSubscriptions()
                                isUpdating = false
                                onDone(summarize(res))
                                dismiss()
                            }
                        } label: {
                            if isUpdating {
                                ProgressView()
                            } else {
                                Label(NSLocalizedString("plugins.sub.sync_all", comment: ""), systemImage: "arrow.triangle.2.circlepath")
                            }
                        }
                        .disabled(isUpdating)
                    }
                }
            }
            .navigationTitle(NSLocalizedString("plugins.subscriptions", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button(NSLocalizedString("common.done", comment: "")) { dismiss() }
                }
            }
        }
    }
}

private struct PluginVariablesSheet: View {
    @Environment(\.dismiss) private var dismiss
    let plugin: InstalledPlugin
    @ObservedObject var manager: PluginManager
    @State private var draft: [String: String]

    init(plugin: InstalledPlugin, manager: PluginManager) {
        self.plugin = plugin
        self.manager = manager
        _draft = State(initialValue: plugin.meta.variables)
    }

    var body: some View {
        CompatNavigationStack {
            Form {
                ForEach(plugin.info.variables) { variable in
                    Section(header: Text(variable.name ?? variable.key), footer: variable.hint.map { Text($0) }) {
                        TextField(variable.key, text: Binding(
                            get: { draft[variable.key] ?? "" },
                            set: { draft[variable.key] = $0 }
                        ))
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)
                    }
                }
            }
            .navigationTitle(plugin.platform)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(NSLocalizedString("common.cancel", comment: "")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(NSLocalizedString("common.confirm", comment: "")) {
                        Task {
                            await manager.setVariables(platform: plugin.platform, values: draft)
                            dismiss()
                        }
                    }
                }
            }
        }
    }
}

private struct PluginAlternativeSheet: View {
    @Environment(\.dismiss) private var dismiss
    let plugin: InstalledPlugin
    @ObservedObject var manager: PluginManager

    var body: some View {
        let candidates = manager.enabledPlugins.filter {
            $0.platform != plugin.platform && $0.supportsMethod("getMediaSource")
        }
        CompatNavigationStack {
            List {
                Button {
                    manager.setAlternative(platform: plugin.platform, alternative: nil)
                    dismiss()
                } label: {
                    HStack {
                        Text(NSLocalizedString("plugins.alt.none", comment: ""))
                        Spacer()
                        if plugin.meta.alternative == nil {
                            Image(systemName: "checkmark").foregroundColor(.accentColor)
                        }
                    }
                }

                ForEach(candidates) { candidate in
                    Button {
                        manager.setAlternative(platform: plugin.platform, alternative: candidate.platform)
                        dismiss()
                    } label: {
                        HStack {
                            Text("\(candidate.displayName) (\(candidate.protocolType.badgeLabel))")
                            Spacer()
                            if plugin.meta.alternative == candidate.platform {
                                Image(systemName: "checkmark").foregroundColor(.accentColor)
                            }
                        }
                    }
                }
            }
            .navigationTitle(NSLocalizedString("plugins.action.alt", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(NSLocalizedString("common.cancel", comment: "")) { dismiss() }
                }
            }
        }
    }
}
