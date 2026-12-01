package com.toriwords.app

import android.net.Uri

/** `SEND text/plain` split (capture-and-enrichment.md#send-text-split). [text] empty = a link-only share. */
data class SendSplit(val text: String, val url: String?, val title: String?) {
    companion object {
        private val urlPattern = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
        private const val TRAILING = ".,;:!?)]}»\"'"
        private val wrappingQuotes = listOf("\"" to "\"", "“" to "”", "«" to "»")

        fun of(text: String?, subject: String?, extraTitle: String?): SendSplit {
            val raw = text.orEmpty()
            var title = subject?.takeIf { it.isNotBlank() } ?: extraTitle?.takeIf { it.isNotBlank() }
            val inText = urlPattern.find(raw)
            val url = (inText ?: title?.let { urlPattern.find(it) })?.value?.trimEnd { it in TRAILING }
            var rest = (if (inText != null && url != null) raw.replaceFirst(url, "") else raw).trim()
            wrappingQuotes.firstOrNull { (open, close) -> rest.length >= 2 && rest.startsWith(open) && rest.endsWith(close) }
                ?.let { rest = rest.substring(1, rest.length - 1) }
            if (title != null && title == url) title = null
            return SendSplit(rest, url, title)
        }
    }
}

/** Packages that start a capture without being its source: the system chooser and resolver. */
private val systemCallers = setOf("android", "com.android.intentresolver", "com.google.android.intentresolver")

/**
 * `source.app` (capture-and-enrichment.md#source-app): the label of `callingPackage`, else of the `android-app://`
 * referrer; null for no caller, ToriWords itself, the system chooser/resolver, or an unresolvable package.
 */
fun sourceApp(callingPackage: String?, referrer: Uri?, selfPackage: String, label: (String) -> String?): String? {
    val pkg = callingPackage ?: referrer?.takeIf { it.scheme == "android-app" }?.host
    if (pkg.isNullOrEmpty() || pkg == selfPackage || pkg in systemCallers) return null
    return label(pkg)?.takeIf { it.isNotBlank() }
}
