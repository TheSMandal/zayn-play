package app.netlify.zaynplay.engine

import java.security.MessageDigest

/** (phase2) Pure resume decisions shared by direct/HLS/updater. No Android. */
object ResumeLogic {
    data class ContentRange(val start: Long?, val end: Long?, val total: Long?, val invalid: Boolean = false)
    enum class Action { APPEND, REWRITE_200, COMPLETE, RESTART_FRESH, RETRY, FATAL }

    fun parseContentRange(h: String?): ContentRange? {
        if (h == null) return null
        val s = h.trim()
        Regex("""^bytes (\d+)-(\d+)/(\d+|\*)$""").matchEntire(s)?.let { m ->
            val start = m.groupValues[1].toLong(); val end = m.groupValues[2].toLong()
            val total = m.groupValues[3].takeIf { it != "*" }?.toLong()
            if (end < start || (total != null && (total <= end || total <= 0)))
                return ContentRange(null, null, null, invalid = true)
            return ContentRange(start, end, total)
        }
        Regex("""^bytes \*/(\d+)$""").matchEntire(s)?.let { m ->
            return ContentRange(null, null, m.groupValues[1].toLong())
        }
        return ContentRange(null, null, null, invalid = true)
    }

    fun decide(code: Int, offset: Long, cr: ContentRange?, contentLength: Long?,
               expectedTotal: Long? = null, storedEtag: String? = null,
               respEtag: String? = null): Action {
        if (code == 416) {
            val t = if (cr?.invalid == false) cr.total else null
            return if (offset > 0 && (t == offset || (t == null && expectedTotal == offset)))
                Action.COMPLETE else if (offset > 0) Action.RESTART_FRESH else Action.FATAL
        }
        if (code == 408 || code == 429 || code >= 500) return Action.RETRY
        if (code == 200) {
            if (contentLength != null && expectedTotal != null && contentLength != expectedTotal)
                return Action.RESTART_FRESH
            return if (offset > 0) Action.REWRITE_200 else Action.APPEND
        }
        if (code != 206) return Action.FATAL
        if (cr == null || cr.invalid || cr.start == null)
            return if (offset > 0) Action.RESTART_FRESH else Action.RETRY
        if (cr.start != offset) return Action.RESTART_FRESH
        if (contentLength != null && cr.end != null &&
            contentLength != cr.end - cr.start + 1) return Action.RETRY
        if (expectedTotal != null && cr.total != null && cr.total != expectedTotal)
            return Action.RESTART_FRESH
        if (isStrongEtag(storedEtag) && isStrongEtag(respEtag) &&
            storedEtag!!.trim() != respEtag!!.trim()) return Action.RESTART_FRESH
        return Action.APPEND
    }

    fun isStrongEtag(e: String?): Boolean =
        e != null && Regex("""^"[^"]+"$""").matches(e.trim())

    fun ifRange(etag: String?, lastModified: String?): String? = when {
        isStrongEtag(etag) -> etag!!.trim()
        !lastModified.isNullOrBlank() -> lastModified
        else -> null
    }

    const val OVERLAP_BYTES = 64L * 1024
    fun requestOffset(partialBytes: Long, hasStrongValidator: Boolean): Long =
        if (partialBytes <= 0 || hasStrongValidator) partialBytes
        else maxOf(0L, partialBytes - OVERLAP_BYTES)

    fun sha256Hex(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun originPath(url: String): String = try {
        val u = java.net.URI(url); "${u.scheme}://${u.host}${u.rawPath}"
    } catch (e: Exception) { url.substringBefore("?").substringBefore("#") }

    data class SegId(val weak: String, val strong: String)
    fun segIdentity(index: Int, seq: Long, durationMs: Long, discSeq: Long,
                    keyCtx: String, mapCtx: String, variant: String, url: String): SegId {
        val weak = sha256Hex(listOf(index, seq, durationMs, discSeq, keyCtx, mapCtx,
            variant, originPath(url)).joinToString("|"))
        return SegId(weak, sha256Hex("$weak|$url"))
    }
    enum class Reuse { REUSE, DISCARD_REDOWNLOAD, DOWNLOAD }
    fun reuseDecision(old: SegId?, new: SegId, structureSame: Boolean): Reuse = when {
        old == null -> Reuse.DOWNLOAD
        old.strong == new.strong -> Reuse.REUSE
        structureSame && old.weak == new.weak -> Reuse.REUSE
        else -> Reuse.DISCARD_REDOWNLOAD
    }
}
