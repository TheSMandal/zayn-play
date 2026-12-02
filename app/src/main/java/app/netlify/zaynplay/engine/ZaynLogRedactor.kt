package app.netlify.zaynplay.engine

/**
 * (v1.0.28 item 9) ONE shared log redactor for every log site in the
 * app. Previously the player/engine each carried their own copy that
 * redacted only the `in=` query parameter, and vendored extractor /
 * resolver code logged full URLs (with whatever signed query string
 * the provider put on them) verbatim. This redactor strips the VALUE
 * of every query parameter whose name looks like a token, signature,
 * key, session or auth code — in a whole URL and in any free text that
 * embeds URLs (e.g. exception messages) — and leaves everything else
 * untouched.
 *
 * LOG OUTPUT ONLY: it never alters functional data. In particular the
 * OAuth `code` + redirect URL pushed to JS at MainActivity.kt:266-273
 * is a functional flow (the JS accounts flow needs the code) and is
 * deliberately NOT passed through here.
 */
object ZaynLogRedactor {

    private val sensitiveParams = setOf(
        "in", "token", "sig", "signature", "auth", "key", "apikey", "api_key",
        "api-key", "access_token", "refresh_token", "id_token", "session",
        "sessionid", "session_id", "sid", "code", "secret", "password",
        "passwd", "credential", "credentials", "oauth_token", "bearer",
        "hd", "st", "expires", "exp", "tokenexp", "expiry",
        "x-amz-signature", "x-amz-credential", "x-amz-security-token",
        "awsaccesskeyid", "md5", "hash", "checksum", "sv", "sr",
    )

    private val paramPattern = Regex(
        "([?&](?:${sensitiveParams.joinToString("|") { Regex.escape(it) }})=)[^&\\s\"'<>]*",
        RegexOption.IGNORE_CASE,
    )
    private val urlPattern = Regex("https?://[^\\s\"'<>]+")
    // (v2.1.24 R-18) Authorization headers and JSON token values are not
    // query parameters, so the patterns above never saw them: redact a
    // `Bearer <token>` value and a JSON `"token": "<value>"` / `"key":
    // "<value>"` value wherever they appear in free text.
    private val bearerPattern = Regex(
        "(Authorization\\s*:\\s*Bearer\\s+)[^\\s\"',}]+",
        RegexOption.IGNORE_CASE,
    )
    private val jsonTokenPattern = Regex(
        "(\"(?:token|access_token|refresh_token|id_token|session|api_key|apikey|secret|password|auth)\"\\s*:\\s*\")[^\"]*(\")",
        RegexOption.IGNORE_CASE,
    )

    /** Redact the signed query values of one URL (or "none" for blank). */
    fun redactUrl(url: String?): String {
        if (url.isNullOrBlank()) return "none"
        return paramPattern.replace(url) { "${it.groupValues[1]}<redacted>" }
    }

    /** Redact every URL embedded in free text (exception messages, log
     * lines) plus any bare `?param=` / `&param=` fragment in it. */
    fun redactText(text: String?): String {
        if (text.isNullOrBlank()) return "none"
        val urlsRedacted = urlPattern.replace(text) { redactUrl(it.value) }
        val paramsRedacted = paramPattern.replace(urlsRedacted) { "${it.groupValues[1]}<redacted>" }
        val bearerRedacted = bearerPattern.replace(paramsRedacted) { "${it.groupValues[1]}<redacted>" }
        return jsonTokenPattern.replace(bearerRedacted) { "${it.groupValues[1]}<redacted>${it.groupValues[2]}" }
    }

    /** Alias for exception-message redaction at log sites. */
    fun redactMessage(message: String?): String = redactText(message)
}
