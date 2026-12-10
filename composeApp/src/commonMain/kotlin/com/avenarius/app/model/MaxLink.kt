package com.avenarius.app.model

/**
 * A link that belongs to Max and should be handled inside the app rather than
 * handed to the browser.
 */
sealed interface MaxLink {
    /**
     * An invite to a chat, channel or user profile — `https://max.ru/<token>`.
     *
     * The URL doesn't say which of the three it is (the protocol's own `linkType` is
     * CHAT / CHANNEL / USER), so the server is asked to resolve it.
     */
    data class Invite(
        /**
         * The invite's hash — the last path segment.
         *
         * This is what the protocol wants: the official client's link router
         * (`ru.ok.messages.utils.Links`) reduces a link to a single path segment (the
         * one after the `join` prefix) and sends that. It also identifies the invite
         * when matching against a chat we already have.
         */
        val token: String,
        /** Host plus path, without scheme or query — a fallback form for the server. */
        val link: String,
        /** The URL exactly as the user tapped it, for opening in a browser. */
        val url: String,
    ) : MaxLink

    /** A conference invite — `https://max.ru/joincall/<id>`. */
    data class JoinCall(
        val id: String,
    ) : MaxLink {
        val url: String get() = "https://max.ru/joincall/$id"
    }
}

internal fun parseGroupCallInvite(raw: String): MaxLink.JoinCall? {
    val value = raw.trim()
    val id = (parseMaxLink(value) as? MaxLink.JoinCall)?.id ?: value.removePrefix("/").removePrefix("joincall/")
    return id.takeIf(GROUP_CALL_TOKEN::matches)?.let { MaxLink.JoinCall(it) }
}

private val GROUP_CALL_TOKEN = Regex("[a-zA-Z0-9_-]+")

/**
 * Recognises a Max link, or returns null for anything else (which belongs in the
 * browser).
 *
 * Deliberately lenient about the scheme and any `www.`: links arrive from messages,
 * QR codes and other apps, and a link that looks like Max but isn't recognised
 * would silently leave the app.
 */
fun parseMaxLink(url: String): MaxLink? {
    val trimmed = url.trim()
    val withoutScheme =
        trimmed
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("max://")
            .removePrefix("www.")
    val hostAndPath = withoutScheme.substringBefore('?').substringBefore('#')
    val host = hostAndPath.substringBefore('/').lowercase()
    if (!isMaxHost(host)) return null
    val path = hostAndPath.substringAfter('/', "").trim('/')
    if (path.isEmpty()) return null
    val segments = path.split('/').filter { it.isNotEmpty() }
    if (segments.first().equals("joincall", ignoreCase = true)) {
        val id = segments.getOrNull(1)?.takeIf(GROUP_CALL_TOKEN::matches) ?: return null
        return MaxLink.JoinCall(id)
    }
    // Everything else is an invite of some kind; the server decides what it points at.
    return MaxLink.Invite(token = segments.last(), link = "$host/$path", url = trimmed)
}

/** True for max.ru / oneme.ru and their subdomains. */
private fun isMaxHost(host: String): Boolean = MAX_HOSTS.any { host == it || host.endsWith(".$it") }

private val MAX_HOSTS = listOf("max.ru", "oneme.ru")
