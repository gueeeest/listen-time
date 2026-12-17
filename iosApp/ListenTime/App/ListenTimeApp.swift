import SwiftUI

@main
struct ListenTimeApp: App {
    @State private var env = AppEnvironment()
    @State private var showPlayerSheet = false

    var body: some Scene {
        WindowGroup {
            RootTabView(showPlayerSheet: $showPlayerSheet)
                .environment(env)
                .task {
                    await env.bootstrapIfNeeded()
                }
                .sheet(isPresented: $showPlayerSheet) {
                    PlayerSheetView()
                        .environment(env)
                }
        }
    }
}

private struct RootTabView: View {
    @Environment(AppEnvironment.self) private var env
    @Binding var showPlayerSheet: Bool

    var body: some View {
        ZStack(alignment: .bottom) {
            TabView {
                NavigationStack {
                    DiscoverView()
                }
                .tabItem {
                    Label(NSLocalizedString("tab.discover", comment: ""), systemImage: "headphones")
                }

                NavigationStack {
                    SearchView()
                }
                .tabItem {
                    Label(NSLocalizedString("tab.search", comment: ""), systemImage: "magnifyingglass")
                }

                NavigationStack {
                    AccountView()
                }
                .tabItem {
                    Label(NSLocalizedString("tab.account", comment: ""), systemImage: "person.crop.circle")
                }
            }

            if env.player.currentTrack != nil {
                MiniPlayerBar {
                    showPlayerSheet = true
                }
                .padding(.horizontal, 12)
                .padding(.bottom, 54)
            }
        }
    }
}
