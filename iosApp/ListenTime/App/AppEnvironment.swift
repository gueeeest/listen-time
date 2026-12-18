import Combine
import Foundation
import ListenTimeCore

/// Application-wide dependency container shared across all SwiftUI scenes via `@EnvironmentObject`.
/// Holds top-level tab ViewModels upfront so tabs render immediately without empty placeholder spinners.
@MainActor
final class AppEnvironment: ObservableObject {
    let core: ListenTimeCoreContainer
    let playbackStore: LocalPlaybackStore
    let settings: AppSettingsStore
    let libraryStore: UserLibraryStore
    let pluginManager: PluginManager
    let musicCatalog: MusicCatalogService
    let player: AudioPlaybackEngine

    let discoverVM: DiscoverViewModel
    let categoriesVM: CategoriesViewModel
    let rankingsVM: RankingsViewModel
    let musicBrowseVM: MusicBrowseViewModel
    let searchVM: SearchViewModel
    let accountVM: AccountViewModel

    @Published private(set) var accountsSnapshot = IosAccountsSnapshot(
        isLoading: true,
        isUnavailable: false,
        accounts: [],
        autoClaim: false
    )
    private var accountSubscription: FlowSubscription?
    private var bootstrapped = false

    init() {
        let keychain = KeychainAccountStore()
        let container = ListenTimeCoreContainer(storage: keychain)
        let store = LocalPlaybackStore()
        let appSettings = AppSettingsStore()
        let library = UserLibraryStore()
        let plugins = PluginManager()
        let catalog = MusicCatalogService(manager: plugins)
        self.core = container
        self.playbackStore = store
        self.settings = appSettings
        self.libraryStore = library
        self.pluginManager = plugins
        self.musicCatalog = catalog
        self.player = AudioPlaybackEngine(
            core: container,
            store: store,
            musicCatalog: catalog,
            libraryStore: library,
            settings: appSettings
        )
        self.discoverVM = DiscoverViewModel(core: container)
        self.categoriesVM = CategoriesViewModel(core: container)
        self.rankingsVM = RankingsViewModel(core: container)
        self.musicBrowseVM = MusicBrowseViewModel(pluginManager: plugins, catalog: catalog)
        self.searchVM = SearchViewModel(core: container)
        self.accountVM = AccountViewModel(core: container)
    }

    func bootstrapIfNeeded() async {
        guard !bootstrapped else { return }
        bootstrapped = true
        accountSubscription = core.observeAccounts { [weak self] snapshot in
            Task { @MainActor in
                self?.accountsSnapshot = snapshot
            }
        }
        try? await core.bootstrap()
        accountsSnapshot = core.currentAccountsSnapshot()
        await pluginManager.startIfNeeded()
    }
}
