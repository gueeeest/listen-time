import Combine
import Foundation
import ListenTimeCore

/// Application-wide dependency container shared across all SwiftUI scenes via `@EnvironmentObject`.
@MainActor
final class AppEnvironment: ObservableObject {
    let core: ListenTimeCoreContainer
    let playbackStore: LocalPlaybackStore
    let player: AudioPlaybackEngine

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
        self.core = container
        self.playbackStore = store
        self.player = AudioPlaybackEngine(core: container, store: store)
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
    }
}
