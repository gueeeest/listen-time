import Foundation

/// Native URLSession HTTP bridge backing MusicFree plugins' `axios` and `fetch`.
/// Mirrors Android's `PluginHttp.kt`: no CORS, exact custom headers (Referer/Cookie/UA),
/// shared in-memory cookie jar across requests unless the plugin supplies its own Cookie header,
/// configurable redirect handling and binary base64 bodies.
final class PluginHttpBridge: NSObject {
    private static let maxBodyBytes = 32 * 1024 * 1024
    private static let defaultTimeoutSeconds: TimeInterval = 60
    private static let bodylessMethods: Set<String> = ["GET", "HEAD"]

    private let cookieLock = NSLock()
    private var storedCookies: [HTTPCookie] = []

    private lazy var redirectingSession: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        config.urlCache = nil
        config.timeoutIntervalForRequest = Self.defaultTimeoutSeconds
        config.timeoutIntervalForResource = Self.defaultTimeoutSeconds
        return URLSession(configuration: config)
    }()

    private lazy var noRedirectDelegate = NoRedirectSessionDelegate()

    private lazy var noRedirectSession: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        config.urlCache = nil
        config.timeoutIntervalForRequest = Self.defaultTimeoutSeconds
        config.timeoutIntervalForResource = Self.defaultTimeoutSeconds
        return URLSession(configuration: config, delegate: noRedirectDelegate, delegateQueue: nil)
    }()

    func execute(requestJson: String) async -> String {
        guard let data = requestJson.data(using: .utf8),
              let raw = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let urlString = raw["url"] as? String,
              let url = URL(string: urlString) else {
            return errorJSON("network")
        }

        let method = ((raw["method"] as? String) ?? "GET").uppercased()
        let headersDict = (raw["headers"] as? [String: Any]) ?? [:]
        let timeoutMs = (raw["timeout"] as? NSNumber)?.doubleValue ?? 0
        let timeoutSeconds = timeoutMs > 0 ? max(1.0, timeoutMs / 1000.0) : Self.defaultTimeoutSeconds
        let binary = (raw["binary"] as? Bool) ?? false
        let maxRedirects = (raw["maxRedirects"] as? NSNumber)?.intValue ?? 5

        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: timeoutSeconds)
        request.httpMethod = method

        var hasContentType = false
        var hasOwnCookie = false
        for (name, rawVal) in headersDict {
            let value: String
            if let s = rawVal as? String { value = s }
            else if let n = rawVal as? NSNumber { value = n.stringValue }
            else { continue }
            if name.caseInsensitiveCompare("content-type") == .orderedSame {
                hasContentType = true
            }
            if name.caseInsensitiveCompare("cookie") == .orderedSame {
                hasOwnCookie = true
            }
            request.setValue(value, forHTTPHeaderField: name)
        }

        if !hasOwnCookie, let cookieHeader = cookieHeader(for: url) {
            request.setValue(cookieHeader, forHTTPHeaderField: "Cookie")
        }

        if !Self.bodylessMethods.contains(method) {
            var bodyData: Data?
            if let b64 = raw["bodyBase64"] as? String, let decoded = Data(base64Encoded: b64) {
                bodyData = decoded
            } else if let text = raw["body"] as? String {
                bodyData = text.data(using: .utf8)
            }
            if !hasContentType && bodyData != nil {
                request.setValue("text/plain;charset=UTF-8", forHTTPHeaderField: "Content-Type")
            }
            request.httpBody = bodyData ?? Data()
        }

        let session = maxRedirects > 0 ? redirectingSession : noRedirectSession
        do {
            let (responseData, response) = try await perform(request: request, on: session)
            guard let httpResponse = response as? HTTPURLResponse else {
                return errorJSON("network")
            }
            if responseData.count > Self.maxBodyBytes {
                return errorJSON("network")
            }
            saveCookies(from: httpResponse)
            return responseJSON(httpResponse: httpResponse, data: responseData, binary: binary)
        } catch let urlError as URLError where urlError.code == .timedOut {
            return errorJSON("timeout")
        } catch {
            return errorJSON("network")
        }
    }

    private func perform(request: URLRequest, on session: URLSession) async throws -> (Data, URLResponse) {
        try await withCheckedThrowingContinuation { continuation in
            let task = session.dataTask(with: request) { data, response, error in
                if let error {
                    continuation.resume(throwing: error)
                } else if let response {
                    continuation.resume(returning: (data ?? Data(), response))
                } else {
                    continuation.resume(throwing: URLError(.badServerResponse))
                }
            }
            task.resume()
        }
    }

    private func saveCookies(from response: HTTPURLResponse) {
        guard let url = response.url else { return }
        var fields: [String: String] = [:]
        for (key, value) in response.allHeaderFields {
            if let k = key as? String, let v = value as? String {
                fields[k] = v
            }
        }
        let incoming = HTTPCookie.cookies(withResponseHeaderFields: fields, for: url)
        guard !incoming.isEmpty else { return }
        cookieLock.lock()
        defer { cookieLock.unlock() }
        for cookie in incoming {
            storedCookies.removeAll {
                $0.name == cookie.name && $0.domain == cookie.domain && $0.path == cookie.path
            }
            storedCookies.append(cookie)
        }
    }

    private func cookieHeader(for url: URL) -> String? {
        guard let host = url.host?.lowercased() else { return nil }
        let path = url.path.isEmpty ? "/" : url.path
        let isSecure = url.scheme?.lowercased() == "https"
        let now = Date()

        cookieLock.lock()
        storedCookies.removeAll { cookie in
            if let expires = cookie.expiresDate, expires < now { return true }
            return false
        }
        let matching = storedCookies.filter { cookie in
            if cookie.isSecure && !isSecure { return false }
            let domain = cookie.domain.lowercased()
            let domainMatch: Bool
            if domain.hasPrefix(".") {
                let bare = String(domain.dropFirst())
                domainMatch = host == bare || host.hasSuffix(domain)
            } else {
                domainMatch = host == domain || host.hasSuffix("." + domain)
            }
            guard domainMatch else { return false }
            return path.hasPrefix(cookie.path)
        }
        cookieLock.unlock()

        guard !matching.isEmpty else { return nil }
        return matching.map { "\($0.name)=\($0.value)" }.joined(separator: "; ")
    }

    private func responseJSON(httpResponse: HTTPURLResponse, data: Data, binary: Bool) -> String {
        var headersList: [[String]] = []
        for (key, value) in httpResponse.allHeaderFields {
            let k = String(describing: key)
            let v = String(describing: value)
            headersList.append([k, v])
        }

        var payload: [String: Any] = [
            "status": httpResponse.statusCode,
            "statusText": HTTPURLResponse.localizedString(forStatusCode: httpResponse.statusCode),
            "url": httpResponse.url?.absoluteString ?? "",
            "headers": headersList,
        ]

        if binary {
            payload["bodyBase64"] = data.base64EncodedString()
        } else {
            let encoding = responseTextEncoding(httpResponse) ?? .utf8
            payload["body"] = String(data: data, encoding: encoding) ?? String(decoding: data, as: UTF8.self)
        }

        guard let encoded = try? JSONSerialization.data(withJSONObject: payload),
              let text = String(data: encoded, encoding: .utf8) else {
            return errorJSON("network")
        }
        return text
    }

    private func responseTextEncoding(_ response: HTTPURLResponse) -> String.Encoding? {
        guard let name = response.textEncodingName else { return nil }
        let cfEncoding = CFStringConvertIANACharSetNameToEncoding(name as CFString)
        guard cfEncoding != kCFStringEncodingInvalidId else { return nil }
        return String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(cfEncoding))
    }

    private func errorJSON(_ code: String) -> String {
        "{\"error\":\"\(code)\"}"
    }
}

private final class NoRedirectSessionDelegate: NSObject, URLSessionTaskDelegate {
    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        completionHandler(nil)
    }
}
