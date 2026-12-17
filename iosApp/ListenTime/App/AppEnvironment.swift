import Foundation
import Observation
import ListenTimeCore

/// Application-wide dependency container shared across all SwiftUI scenes via `@Environment`.
@MainActor
@Observable
final class AppEnvironment {
    let core: ListenTimeCoreContainer
    let playbackStore: LocalPlaybackStore
    let player: AudioPlaybackEngine

    private(set) var accountsSnapshot = IosAccountsSnapshot(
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

        self.accountSubscription = container.observeAccounts { [weak self] snapshot in
            Task { @MainActor in
                self?.accountsSnapshot = snapshot
            }
        }
    }

    func bootstrapIfNeeded() async {
        guard !bootstrapped else { return }
        bootstrapped = true
        try? await core.bootstrap()
    }
}
