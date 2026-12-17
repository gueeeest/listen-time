package io.github.marckuku.listentime.core.protocol

import io.github.marckuku.listentime.core.model.Track
import java.io.File
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** JVM/Android compatibility accessors preserving zero-diff callers in :core:media and :core:download. */
val PlaybackAuthorization.url: HttpUrl?
    get() = urlString?.toHttpUrlOrNull()

val PlaybackAuthorization.localFile: File?
    get() = localPath?.let(::File)

fun PlaybackAuthorization.Companion.offline(
    track: Track,
    file: File,
    accountIdentity: String,
    credentialsVersion: String?,
): PlaybackAuthorization = offlinePath(track, file.path, accountIdentity, credentialsVersion)

/** Used for every Media3/OkHttp request, including redirect hops; never add API headers to a media request. */
fun validatePlaybackUrl(raw: String): HttpUrl = validatePlaybackUrlString(raw).toHttpUrl()
