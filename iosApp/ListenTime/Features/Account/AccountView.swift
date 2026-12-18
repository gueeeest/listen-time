import SwiftUI
import ListenTimeCore

struct AccountView: View {
    @EnvironmentObject private var env: AppEnvironment

    var body: some View {
        AccountContentView(vm: env.accountVM, pluginManager: env.pluginManager)
            .navigationTitle(NSLocalizedString("account.title", comment: ""))
            .onAppear {
                Task { await env.bootstrapIfNeeded() }
            }
    }
}

private struct AccountContentView: View {
    @EnvironmentObject private var env: AppEnvironment
    @ObservedObject var vm: AccountViewModel
    @ObservedObject var pluginManager: PluginManager

    var body: some View {
        let snapshot = env.accountsSnapshot
        List {
            if snapshot.isUnavailable {
                Section {
                    Label(NSLocalizedString("account.unavailable", comment: ""), systemImage: "exclamationmark.lock")
                        .foregroundStyle(.orange)
                }
            }

            if let error = vm.errorMessage {
                Section {
                    Text(error).foregroundStyle(.red).font(.footnote)
                }
            }

            Section(NSLocalizedString("account.accounts", comment: "")) {
                if snapshot.isLoading {
                    ProgressView(NSLocalizedString("common.loading", comment: ""))
                } else if snapshot.accounts.isEmpty {
                    Text(NSLocalizedString("account.empty", comment: ""))
                        .foregroundStyle(.secondary)
                        .font(.footnote)
                } else {
                    ForEach(snapshot.accounts, id: \.identity) { account in
                        accountRow(account)
                    }
                }
            }

            if !snapshot.accounts.isEmpty {
                Section {
                    Toggle(
                        NSLocalizedString("account.auto_claim", comment: ""),
                        isOn: Binding(
                            get: { snapshot.autoClaim },
                            set: { enabled in Task { await vm.setAutoClaim(enabled) } }
                        )
                    )
                }
            }

            Section {
                Button {
                    vm.showSmsSheet = true
                } label: {
                    Label(NSLocalizedString("account.add_sms", comment: ""), systemImage: "iphone")
                }

                Button {
                    vm.showCookieSheet = true
                } label: {
                    Label(NSLocalizedString("account.add_cookie", comment: ""), systemImage: "key")
                }
            }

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
        }
        .listStyle(.insetGrouped)
        .disabled(vm.isBusy)
        .safeAreaInset(edge: .bottom) {
            Color.clear.frame(height: 80)
        }
        .sheet(isPresented: $vm.showSmsSheet) {
            SmsLoginSheet(vm: vm)
        }
        .sheet(isPresented: $vm.showCookieSheet) {
            CookieImportSheet(vm: vm)
        }
    }

    private func accountRow(_ account: AccountSummary) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("UID \(account.uid) (\(account.deviceHint))")
                    .font(.headline)
                Spacer()
                if account.primary {
                    Text(NSLocalizedString("account.primary", comment: ""))
                        .font(.caption2.bold())
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Color.accentColor.opacity(0.16))
                        .foregroundStyle(Color.accentColor)
                        .clipShape(Capsule())
                }
                if account.expired {
                    Text(NSLocalizedString("account.expired", comment: ""))
                        .font(.caption2.bold())
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Color.red.opacity(0.16))
                        .foregroundStyle(.red)
                        .clipShape(Capsule())
                }
            }

            Text(String(format: NSLocalizedString("account.remaining", comment: ""), formatQuota(account.quota.remainingSeconds)))
                .font(.subheadline)
                .foregroundStyle(.secondary)

            HStack(spacing: 12) {
                Button(NSLocalizedString("account.refresh", comment: "")) {
                    Task { await vm.refreshQuota(identity: account.identity) }
                }
                .buttonStyle(.bordered)
                .controlSize(.small)

                Button(NSLocalizedString("account.claim", comment: "")) {
                    Task { await vm.claimReward(identity: account.identity) }
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.small)
                .disabled(account.expired || account.rewardPaused)

                if !account.primary {
                    Button(NSLocalizedString("account.set_primary", comment: "")) {
                        Task { await vm.setPrimary(identity: account.identity) }
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                }

                Spacer()

                Button(role: .destructive) {
                    Task { await vm.remove(identity: account.identity) }
                } label: {
                    Image(systemName: "trash")
                }
                .buttonStyle(.borderless)
            }
        }
        .padding(.vertical, 4)
    }

    private func formatQuota(_ seconds: Int64) -> String {
        let total = max(0, seconds)
        let hours = total / 3600
        let minutes = (total % 3600) / 60
        if hours > 0 {
            return "\(hours)h \(minutes)m"
        }
        return "\(minutes)m"
    }
}

private struct SmsLoginSheet: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var vm: AccountViewModel

    var body: some View {
        CompatNavigationStack {
            Form {
                Section {
                    TextField(NSLocalizedString("login.sms.phone", comment: ""), text: $vm.phoneNumber)
                        .keyboardType(.phonePad)

                    HStack {
                        TextField(NSLocalizedString("login.sms.code", comment: ""), text: $vm.smsCode)
                            .keyboardType(.numberPad)
                        Button(NSLocalizedString("login.sms.send", comment: "")) {
                            vm.requestCaptchaForSms()
                        }
                        .disabled(vm.phoneNumber.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || vm.isBusy)
                    }
                }

                if let error = vm.errorMessage {
                    Section {
                        Text(error).foregroundStyle(.red).font(.footnote)
                    }
                }

                Section {
                    Button {
                        Task { await vm.verifySmsCode() }
                    } label: {
                        HStack {
                            Spacer()
                            if vm.isBusy { ProgressView() } else { Text(NSLocalizedString("login.sms.submit", comment: "")) }
                            Spacer()
                        }
                    }
                    .disabled(vm.challengeId == nil || vm.smsCode.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || vm.isBusy)
                }
            }
            .navigationTitle(NSLocalizedString("login.sms.title", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button(NSLocalizedString("common.cancel", comment: "")) { dismiss() }
                }
            }
            .sheet(isPresented: $vm.showCaptchaSheet) {
                GeetestCaptchaSheet(captchaId: vm.captchaId) { payload in
                    Task { await vm.handleCaptchaProof(payload) }
                }
            }
        }
    }
}

private struct CookieImportSheet: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var vm: AccountViewModel

    var body: some View {
        CompatNavigationStack {
            Form {
                Section {
                    TextEditor(text: $vm.cookieInput)
                        .frame(minHeight: 140)
                        .font(.footnote.monospaced())
                } footer: {
                    Text(NSLocalizedString("login.cookie.hint", comment: ""))
                }

                if let error = vm.errorMessage {
                    Section {
                        Text(error).foregroundStyle(.red).font(.footnote)
                    }
                }

                Section {
                    Button {
                        Task { await vm.importCookie() }
                    } label: {
                        HStack {
                            Spacer()
                            if vm.isBusy { ProgressView() } else { Text(NSLocalizedString("login.cookie.submit", comment: "")) }
                            Spacer()
                        }
                    }
                    .disabled(vm.cookieInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || vm.isBusy)
                }
            }
            .navigationTitle(NSLocalizedString("login.cookie.title", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button(NSLocalizedString("common.cancel", comment: "")) { dismiss() }
                }
            }
        }
    }
}
