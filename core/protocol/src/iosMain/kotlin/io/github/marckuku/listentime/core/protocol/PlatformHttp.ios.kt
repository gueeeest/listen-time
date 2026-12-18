package io.github.marckuku.listentime.core.protocol

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSURLResponse
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSURLSessionTaskDelegateProtocol
import platform.Foundation.NSURLErrorClientCertificateRejected
import platform.Foundation.NSURLErrorClientCertificateRequired
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorSecureConnectionFailed
import platform.Foundation.NSURLErrorServerCertificateHasBadDate
import platform.Foundation.NSURLErrorServerCertificateHasUnknownRoot
import platform.Foundation.NSURLErrorServerCertificateNotYetValid
import platform.Foundation.NSURLErrorServerCertificateUntrusted
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.Foundation.valueForHTTPHeaderField
import platform.darwin.NSObject

internal actual fun createDefaultHttpExecutor(writeTimeoutSeconds: Long): HttpExecutor =
    NsUrlSessionExecutor(writeTimeoutSeconds)

private class NoRedirectDelegate : NSObject(), NSURLSessionTaskDelegateProtocol {
    override fun URLSession(
        session: NSURLSession,
        task: NSURLSessionTask,
        willPerformHTTPRedirection: NSHTTPURLResponse,
        newRequest: NSURLRequest,
        completionHandler: (NSURLRequest?) -> Unit,
    ) {
        // Match OkHttp followRedirects(false): surface 3xx responses directly to the caller.
        completionHandler(null)
    }
}

internal class NsUrlSessionExecutor(private val writeTimeoutSeconds: Long = 25) : HttpExecutor {
    private val delegate = NoRedirectDelegate()
    private val session: NSURLSession = NSURLSession.sessionWithConfiguration(
        configuration = NSURLSessionConfiguration.ephemeralSessionConfiguration.apply {
            HTTPCookieStorage = null
            HTTPShouldSetCookies = false
            URLCache = null
            timeoutIntervalForRequest = 15.0
            timeoutIntervalForResource = maxOf(15.0, writeTimeoutSeconds.toDouble())
        },
        delegate = delegate,
        delegateQueue = null,
    )

    override suspend fun execute(request: HttpRequest, maxBytes: Int): HttpReply = suspendCancellableCoroutine { continuation ->
        val nsUrl = NSURL.URLWithString(request.url)
        if (nsUrl == null) {
            continuation.resumeWithException(HttpTransportException(null, null, IllegalArgumentException("Invalid URL")))
            return@suspendCancellableCoroutine
        }
        val urlRequest = NSMutableURLRequest(
            uRL = nsUrl,
            cachePolicy = NSURLRequestReloadIgnoringLocalCacheData,
            timeoutInterval = maxOf(25.0, writeTimeoutSeconds.toDouble()),
        )
        urlRequest.setHTTPMethod(request.method)
        var hasContentType = false
        for ((name, value) in request.headers) {
            if (name.equals("Content-Type", ignoreCase = true)) hasContentType = true
            urlRequest.setValue(value, forHTTPHeaderField = name)
        }
        if (request.contentType != null && !hasContentType) {
            urlRequest.setValue(request.contentType, forHTTPHeaderField = "Content-Type")
        }
        request.body?.let { urlRequest.setHTTPBody(it.toNSData()) }

        val task = session.dataTaskWithRequest(urlRequest) { data: NSData?, response: NSURLResponse?, error: NSError? ->
            if (!continuation.isActive) return@dataTaskWithRequest
            if (error != null) {
                val isTls = error.domain == NSURLErrorDomain && error.code in TlsErrorCodes
                continuation.resumeWithException(
                    HttpTransportException(
                        status = null,
                        retryAfter = null,
                        cause = Exception(error.localizedDescription),
                        isTlsError = isTls,
                    ),
                )
                return@dataTaskWithRequest
            }
            val httpResponse = response as? NSHTTPURLResponse
            if (httpResponse == null) {
                continuation.resumeWithException(
                    HttpTransportException(null, null, IllegalStateException("Non-HTTP response")),
                )
                return@dataTaskWithRequest
            }
            val status = httpResponse.statusCode.toInt()
            val retryAfter = httpResponse.valueForHTTPHeaderField("Retry-After")
            val expectedLength = httpResponse.expectedContentLength
            if (expectedLength > maxBytes.toLong()) {
                continuation.resume(HttpReply(status, retryAfter, null))
                return@dataTaskWithRequest
            }
            val bodyBytes = when {
                data == null -> ByteArray(0)
                data.length.toLong() > maxBytes.toLong() -> null
                else -> data.toByteArray()
            }
            continuation.resume(HttpReply(status, retryAfter, bodyBytes))
        }

        continuation.invokeOnCancellation { task.cancel() }
        task.resume()
    }

    private companion object {
        val TlsErrorCodes = setOf(
            NSURLErrorSecureConnectionFailed,
            NSURLErrorServerCertificateHasBadDate,
            NSURLErrorServerCertificateUntrusted,
            NSURLErrorServerCertificateHasUnknownRoot,
            NSURLErrorServerCertificateNotYetValid,
            NSURLErrorClientCertificateRejected,
            NSURLErrorClientCertificateRequired,
        )
    }
}
