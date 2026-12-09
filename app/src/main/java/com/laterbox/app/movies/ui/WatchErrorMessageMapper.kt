package com.laterbox.app.movies.ui

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import org.json.JSONException

enum class WatchErrorCategory {
    OFFLINE,
    TIMEOUT,
    RATE_LIMITED,
    AUTH_REQUIRED,
    NOT_FOUND,
    PROVIDER_UNAVAILABLE,
    PARSE_ERROR,
    UNEXPECTED
}

data class ClassifiedWatchError(
    val category: WatchErrorCategory,
    val userMessage: String,
    val isRetryable: Boolean
)

/**
 * Maps raw network, provider, and parsing exceptions into consistent, human-readable
 * Watch error messages without leaking raw Java/OkHttp exception strings or bare HTTP codes.
 */
object WatchErrorMessageMapper {

    fun classify(
        throwable: Throwable?,
        fallbackMessage: String = "Something went wrong. Please try again."
    ): ClassifiedWatchError {
        if (throwable == null) {
            return ClassifiedWatchError(
                category = WatchErrorCategory.UNEXPECTED,
                userMessage = fallbackMessage,
                isRetryable = true
            )
        }

        val root = unwrapRootCause(throwable)
        val raw = (throwable.message ?: root.message).orEmpty().trim()
        val lower = raw.lowercase()

        return when {
            root is UnknownHostException || root is ConnectException ||
                lower.contains("unable to resolve host") ||
                lower.contains("failed to connect") ||
                lower.contains("network is unreachable") ||
                lower.contains("no address associated") -> ClassifiedWatchError(
                category = WatchErrorCategory.OFFLINE,
                userMessage = "You appear to be offline. Check your connection and try again.",
                isRetryable = true
            )

            root is SocketTimeoutException ||
                lower.contains("timed out") ||
                lower.contains("timeout") -> ClassifiedWatchError(
                category = WatchErrorCategory.TIMEOUT,
                userMessage = "The request took too long to respond. Please try again.",
                isRetryable = true
            )

            root is SSLException ||
                lower.contains("sslhandshake") ||
                lower.contains("certpathvalidator") -> ClassifiedWatchError(
                category = WatchErrorCategory.OFFLINE,
                userMessage = "Couldn't establish a secure connection. Check your network or device clock and try again.",
                isRetryable = true
            )

            lower.contains("429") || lower.contains("too many requests") || lower.contains("rate limit") -> ClassifiedWatchError(
                category = WatchErrorCategory.RATE_LIMITED,
                userMessage = "Too many requests right now. Wait a moment and try again.",
                isRetryable = true
            )

            lower.contains("401") || lower.contains("403") || lower.contains("unauthorized") || lower.contains("forbidden") -> ClassifiedWatchError(
                category = WatchErrorCategory.AUTH_REQUIRED,
                userMessage = "This content is currently restricted or requires re-authorization.",
                isRetryable = false
            )

            lower.contains("404") || lower.contains("not found") -> ClassifiedWatchError(
                category = WatchErrorCategory.NOT_FOUND,
                userMessage = "This title or resource could not be found.",
                isRetryable = false
            )

            lower.contains("500") || lower.contains("502") || lower.contains("503") || lower.contains("504") ||
                lower.contains("service unavailable") || lower.contains("bad gateway") -> ClassifiedWatchError(
                category = WatchErrorCategory.PROVIDER_UNAVAILABLE,
                userMessage = "The catalogue service is temporarily unavailable. Please try again shortly.",
                isRetryable = true
            )

            root is JSONException || lower.contains("json") || lower.contains("malformed") || lower.contains("parse") -> ClassifiedWatchError(
                category = WatchErrorCategory.PARSE_ERROR,
                userMessage = "Received an unexpected response from the catalogue service. Please try again.",
                isRetryable = true
            )

            root is IOException -> ClassifiedWatchError(
                category = WatchErrorCategory.OFFLINE,
                userMessage = "Connection interrupted. Check your network and try again.",
                isRetryable = true
            )

            isUserFriendlyMessage(raw) -> ClassifiedWatchError(
                category = WatchErrorCategory.UNEXPECTED,
                userMessage = raw,
                isRetryable = true
            )

            else -> ClassifiedWatchError(
                category = WatchErrorCategory.UNEXPECTED,
                userMessage = fallbackMessage,
                isRetryable = true
            )
        }
    }

    fun toUserMessage(
        throwable: Throwable?,
        fallbackMessage: String = "Something went wrong. Please try again."
    ): String = classify(throwable, fallbackMessage).userMessage

    private fun unwrapRootCause(t: Throwable): Throwable {
        var curr: Throwable = t
        var depth = 0
        while (curr.cause != null && curr.cause !== curr && depth < 6) {
            curr = curr.cause!!
            depth++
        }
        return curr
    }

    private fun isUserFriendlyMessage(raw: String): Boolean {
        if (raw.isBlank() || raw.length > 180) return false
        val technicalMarkers = listOf(
            "exception",
            "java.",
            "kotlin.",
            "okhttp",
            "retrofit",
            "http ",
            "errno",
            "econn",
            "socket",
            "nullpointer",
            "illegalstate",
            "://",
            "stacktrace"
        )
        val lower = raw.lowercase()
        return technicalMarkers.none { lower.contains(it) }
    }
}
