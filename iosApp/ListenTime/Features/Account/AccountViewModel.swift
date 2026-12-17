import Foundation
import Observation
import ListenTimeCore

struct CaptchaProofPayload {
    let lotNumber: String
    let passToken: String
    let genTime: String
    let captchaOutput: String
}

@MainActor
@Observable
final class AccountViewModel {
    private let core: ListenTimeCoreContainer

    var phoneNumber = ""
    var smsCode = ""
    var cookieInput = ""
    var showCaptchaSheet = false
    var showSmsSheet = false
    var showCookieSheet = false

    private(set) var challengeId: String?
    private(set) var isBusy = false
    private(set) var statusMessage: String?
    private(set) var errorMessage: String?

    init(core: ListenTimeCoreContainer) {
        self.core = core
    }

    var captchaId: String {
        core.captchaId()
    }

    func requestCaptchaForSms() {
        errorMessage = nil
        let trimmed = phoneNumber.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        showCaptchaSheet = true
    }

    func handleCaptchaProof(_ payload: CaptchaProofPayload) async {
        showCaptchaSheet = false
        isBusy = true
        errorMessage = nil
        do {
            let challenge = try await core.sendSmsCode(
                mobile: phoneNumber.trimmingCharacters(in: .whitespacesAndNewlines),
                lot: payload.lotNumber,
                passToken: payload.passToken,
                genTime: payload.genTime,
                captchaOutput: payload.captchaOutput
            )
            challengeId = challenge.id
            isBusy = false
        } catch {
            errorMessage = error.localizedDescription
            isBusy = false
        }
    }

    func verifySmsCode() async {
        guard let challengeId else { return }
        isBusy = true
        errorMessage = nil
        do {
            _ = try await core.verifySmsAndImport(
                challengeId: challengeId,
                code: smsCode.trimmingCharacters(in: .whitespacesAndNewlines),
                makePrimary: true
            )
            smsCode = ""
            self.challengeId = nil
            showSmsSheet = false
            isBusy = false
        } catch {
            errorMessage = error.localizedDescription
            isBusy = false
        }
    }

    func importCookie() async {
        let raw = cookieInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty else { return }
        isBusy = true
        errorMessage = nil
        do {
            try await core.importCookieString(cookieOrJson: raw, makePrimary: true)
            cookieInput = ""
            showCookieSheet = false
            isBusy = false
        } catch {
            errorMessage = error.localizedDescription
            isBusy = false
        }
    }

    func refreshQuota(identity: String) async {
        isBusy = true
        errorMessage = nil
        do {
            try await core.refreshAccountQuota(identity: identity)
        } catch {
            errorMessage = error.localizedDescription
        }
        isBusy = false
    }

    func claimReward(identity: String) async {
        isBusy = true
        errorMessage = nil
        do {
            try await core.claimRewardOnce(identity: identity)
        } catch {
            errorMessage = error.localizedDescription
        }
        isBusy = false
    }

    func setPrimary(identity: String) async {
        isBusy = true
        errorMessage = nil
        do {
            try await core.setPrimaryAccount(identity: identity)
        } catch {
            errorMessage = error.localizedDescription
        }
        isBusy = false
    }

    func remove(identity: String) async {
        isBusy = true
        errorMessage = nil
        do {
            try await core.removeAccount(identity: identity)
        } catch {
            errorMessage = error.localizedDescription
        }
        isBusy = false
    }

    func setAutoClaim(_ enabled: Bool) async {
        do {
            try await core.setAutoClaim(enabled: enabled)
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}
