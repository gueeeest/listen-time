import SwiftUI

@main
struct ListenTimeApp: App {
    @StateObject private var env = AppEnvironment()
    @State private var showPlayerSheet = false

    var body: some Scene {
        WindowGroup {
            RootShellView(settings: env.settings, showPlayerSheet: $showPlayerSheet)
                .environmentObject(env)
                .environmentObject(env.player)
                .onAppear {
                    Task { await env.bootstrapIfNeeded() }
                }
                .sheet(isPresented: $showPlayerSheet) {
                    PlayerSheetView()
                        .environmentObject(env)
                        .environmentObject(env.player)
                        .preferredColorScheme(env.settings.themeMode.colorScheme)
                }
        }
    }
}

private struct RootShellView: View {
    @EnvironmentObject private var player: AudioPlaybackEngine
    @ObservedObject var settings: AppSettingsStore
    @Binding var showPlayerSheet: Bool
    @State private var selectedTab: Int
    @State private var didApplyStartupTab = false

    init(settings: AppSettingsStore, showPlayerSheet: Binding<Bool>) {
        self.settings = settings
        self._showPlayerSheet = showPlayerSheet
        let initial: Int
        switch settings.startupTab {
        case .listen: initial = 0
        case .music: initial = 1
        case .library: initial = 2
        }
        self._selectedTab = State(initialValue: initial)
    }

    var body: some View {
        ZStack(alignment: .bottom) {
            TabView(selection: $selectedTab) {
                CompatNavigationStack {
                    DiscoverView()
                }
                .tabItem {
                    Label(NSLocalizedString("tab.listen", comment: ""), systemImage: "headphones")
                }
                .tag(0)

                CompatNavigationStack {
                    MusicView()
                }
                .tabItem {
                    Label(NSLocalizedString("tab.music", comment: ""), systemImage: "music.note")
                }
                .tag(1)

                CompatNavigationStack {
                    LibraryView()
                }
                .tabItem {
                    Label(NSLocalizedString("tab.library", comment: ""), systemImage: "clock.arrow.circlepath")
                }
                .tag(2)

                CompatNavigationStack {
                    MeView()
                }
                .tabItem {
                    Label(NSLocalizedString("tab.me", comment: ""), systemImage: "person.crop.circle")
                }
                .tag(3)
            }

            if player.nowPlaying != nil {
                MiniPlayerBar {
                    showPlayerSheet = true
                }
                .padding(.horizontal, 12)
                .padding(.bottom, 54)
            }
        }
        .preferredColorScheme(settings.themeMode.colorScheme)
    }
}
