import Security
import SwiftUI
import UIKit
import WebKit

/// Locked-down WKWebView presenting the official Geetest v4 challenge inside a non-persistent
/// website data store with a per-session 256-bit nonce and strict Geetest host allowlist.
struct GeetestCaptchaSheet: View {
    @Environment(\.dismiss) private var dismiss
    let captchaId: String
    let onProof: (CaptchaProofPayload) -> Void

    @State private var failed = false

    var body: some View {
        CompatNavigationStack {
            ZStack {
                if failed {
                    EmptyPlaceholderView(
                        title: NSLocalizedString("login.captcha.title", comment: ""),
                        systemImage: "exclamationmark.shield",
                        description: NSLocalizedString("login.captcha.failed", comment: "")
                    )
                } else {
                    GeetestWebViewRepresentable(
                        captchaId: captchaId,
                        onProof: { payload in
                            onProof(payload)
                            dismiss()
                        },
                        onFailure: { failed = true },
                        onClose: { dismiss() }
                    )
                }
            }
            .navigationTitle(NSLocalizedString("login.captcha.title", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button(NSLocalizedString("common.cancel", comment: "")) { dismiss() }
                }
            }
        }
    }
}

private struct GeetestWebViewRepresentable: UIViewRepresentable {
    let captchaId: String
    let onProof: (CaptchaProofPayload) -> Void
    let onFailure: () -> Void
    let onClose: () -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onProof: onProof, onFailure: onFailure, onClose: onClose)
    }

    func makeUIView(context: Context) -> WKWebView {
        let controller = WKUserContentController()
        controller.add(context.coordinator, name: Coordinator.bridgeName)

        let config = WKWebViewConfiguration()
        config.userContentController = controller
        config.websiteDataStore = .nonPersistent()

        let webView = WKWebView(frame: .zero, configuration: config)
        webView.navigationDelegate = context.coordinator
        webView.isOpaque = false
        webView.backgroundColor = .clear

        let language = Locale.preferredLanguages.first?.hasPrefix("zh") == true ? "zho" : "eng"
        let html = context.coordinator.buildDocument(captchaId: captchaId, language: language)
        webView.loadHTMLString(html, baseURL: URL(string: "https://static.geetest.com/"))
        return webView
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    static func dismantleUIView(_ uiView: WKWebView, coordinator: Coordinator) {
        uiView.configuration.userContentController.removeScriptMessageHandler(forName: Coordinator.bridgeName)
        uiView.stopLoading()
    }

    final class Coordinator: NSObject, WKScriptMessageHandler, WKNavigationDelegate {
        static let bridgeName = "listenTimeCaptcha"
        private static let allowedDomains = ["geetest.com", "geevisit.com", "gsensebot.com"]

        private let nonce: String
        private let onProof: (CaptchaProofPayload) -> Void
        private let onFailure: () -> Void
        private let onClose: () -> Void
        private var finished = false

        init(
            onProof: @escaping (CaptchaProofPayload) -> Void,
            onFailure: @escaping () -> Void,
            onClose: @escaping () -> Void
        ) {
            self.nonce = Self.generateNonce()
            self.onProof = onProof
            self.onFailure = onFailure
            self.onClose = onClose
        }

        func buildDocument(captchaId: String, language: String) -> String {
            """
            <!DOCTYPE html>
            <html>
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no" />
              <script src="https://static.geetest.com/v4/gt4.js"></script>
              <style>html,body{margin:0;padding:0;height:100%;background:transparent;}</style>
            </head>
            <body>
            <script>
              (function() {
                var nonce = "\(nonce)";
                function send(kind, value) {
                  window.webkit.messageHandlers.\(Self.bridgeName).postMessage({ nonce: nonce, kind: kind, value: value || null });
                }
                if (typeof initGeetest4 !== 'function') { send('error'); return; }
                initGeetest4({ captchaId: "\(captchaId)", product: 'bind', language: "\(language)" }, function(captcha) {
                  captcha.onReady(function() { send('ready'); captcha.showCaptcha(); });
                  captcha.onSuccess(function() { send('success', captcha.getValidate()); });
                  captcha.onError(function() { send('error'); });
                  captcha.onClose(function() { send('close'); });
                });
              })();
            </script>
            </body>
            </html>
            """
        }

        func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
            guard !finished,
                  message.name == Self.bridgeName,
                  let body = message.body as? [String: Any],
                  let msgNonce = body["nonce"] as? String,
                  msgNonce == nonce,
                  let kind = body["kind"] as? String else { return }

            switch kind {
            case "success":
                guard let value = body["value"] as? [String: Any],
                      let lot = value["lot_number"] as? String,
                      let passToken = value["pass_token"] as? String,
                      let genTime = value["gen_time"] as? String,
                      let output = value["captcha_output"] as? String else {
                    finished = true
                    onFailure()
                    return
                }
                finished = true
                onProof(CaptchaProofPayload(lotNumber: lot, passToken: passToken, genTime: genTime, captchaOutput: output))
            case "error":
                finished = true
                onFailure()
            case "close":
                finished = true
                onClose()
            default:
                break
            }
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction,
            decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
        ) {
            guard let url = navigationAction.request.url else {
                decisionHandler(.cancel)
                return
            }
            if url.absoluteString == "about:blank" {
                decisionHandler(.allow)
                return
            }
            if url.scheme == "https",
               let host = url.host?.lowercased(),
               Self.allowedDomains.contains(where: { host == $0 || host.hasSuffix(".\($0)") }) {
                decisionHandler(.allow)
            } else {
                decisionHandler(.cancel)
            }
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            guard !finished else { return }
            finished = true
            onFailure()
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            guard !finished else { return }
            finished = true
            onFailure()
        }

        func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
            guard !finished else { return }
            finished = true
            onFailure()
        }

        private static func generateNonce() -> String {
            var bytes = [UInt8](repeating: 0, count: 32)
            _ = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
            return Data(bytes).base64EncodedString()
                .replacingOccurrences(of: "+", with: "-")
                .replacingOccurrences(of: "/", with: "_")
                .replacingOccurrences(of: "=", with: "")
        }
    }
}
