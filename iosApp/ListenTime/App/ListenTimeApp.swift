import SwiftUI

@main
struct ListenTimeApp: App {
    @StateObject private var env = AppEnvironment()
    @State private var showPlayerSheet = false

    var body: some Scene {
        WindowGroup {
            RootTabView(showPlayerSheet: $showPlayerSheet)
                .environmentObject(env)
                .environmentObject(env.player)
                .onAppear {
                    Task { await env.bootstrapIfNeeded() }
                }
                .sheet(isPresented: $showPlayerSheet) {
                    PlayerSheetView()
                        .environmentObject(env)
                        .environmentObject(env.player)
                }
        }
    }
}

private struct RootTabView: View {
    @EnvironmentObject private var player: AudioPlaybackEngine
    @Binding var showPlayerSheet: Bool

    var body: some View {
        ZStack(alignment: .bottom) {
            TabView {
                CompatNavigationStack {
                    DiscoverView()
                }
                .tabItem {
                    Label(NSLocalizedString("tab.discover", comment: ""), systemImage: "headphones")
                }

                CompatNavigationStack {
                    MusicView()
                }
                .tabItem {
                    Label(NSLocalizedString("tab.music", comment: ""), systemImage: "music.note")
                }

                CompatNavigationStack {
                    SearchView()
                }
                .tabItem {
                    Label(NSLocalizedString("tab.search", comment: ""), systemImage: "magnifyingglass")
                }

                CompatNavigationStack {
                    AccountView()
                }
                .tabItem {
                    Label(NSLocalizedString("tab.account", comment: ""), systemImage: "person.crop.circle")
                }
            }

            if player.nowPlaying != nil {
                MiniPlayerBar {
                    showPlayerSheet = true
                }
                .padding(.horizontal, 12)
                .padding(.bottom, 54)
            }
        }
    }
}
