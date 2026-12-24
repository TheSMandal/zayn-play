package app.netlify.zaynplay.ui.account

import app.netlify.zaynplay.ui.home.ZaynI18n

/**
 * (Phase 3) String literals copied from zaynplay-app.html (audit §3.6,
 * §9.5, §14). Error map zpAuthReqErr (HTML:6684-6700) string-for-string;
 * updater check errors from doAct checkUpdate (HTML:14165-14189);
 * download state text from dlStateText / dlProgressText
 * (HTML:10816-10838). No new wording invented on error paths.
 */
object AccountStrings {
    /** zpAuthReqErr — status/code -> user-facing message.
     * (v2.1.24) bn=true -> Bengali, following the BrowseStrings Fix-19
     * pattern. (v2.11.4) Server-supplied `message` text is never
     * passed through (English-only); codes map to local strings. */
    fun authReqError(
        status: Int,
        code: String,
        message: String,
        bn: Boolean = false,
        retryAfterSec: Long = 0L,
    ): String = when {
        status == 404 -> ZaynI18n.t("Account not found — please sign up first.", "অ্যাকাউন্ট পাওয়া যায়নি — প্রথমে সাইন আপ করুন।")
        status == 409 -> ZaynI18n.t("An account already exists for this email — please log in instead.", "এই ইমেলে অ্যাকাউন্ট আছে — লগ ইন করুন।")
        // (v2.9.0 F17) Honest retry wait from the server's
        // retry_after, in minutes, single-language.
        status == 429 -> {
            val mins = ((retryAfterSec + 59) / 60).coerceAtLeast(1)
            if (retryAfterSec > 0) {
                ZaynI18n.t("Too many code requests — please try again in \$mins minute(s).", "অনেকবার কোড চাওয়া হয়েছে — \$mins মিনিট পরে আবার চেষ্টা করুন।", "mins" to (mins))
            } else {
                ZaynI18n.t("Too many code requests. Please try again later.", "অনেকবার কোড চাওয়া হয়েছে — পরে আবার চেষ্টা করুন।")
            }
        }
        code == "account_banned" || status == 403 -> ZaynI18n.t("This account has been banned — please contact Zayn Play support.", "এই অ্যাকাউন্ট বন্ধ করা হয়েছে — Zayn Play সাপোর্টে যোগাযোগ করুন।")
        code == "invalid_name" -> ZaynI18n.t("Please enter your name.", "আপনার নাম লিখুন।")
        code == "invalid_mobile_number" -> ZaynI18n.t("Please enter a valid mobile number.", "সঠিক মোবাইল নম্বর লিখুন।")
        code == "invalid_sex" -> ZaynI18n.t("Please choose Male or Female.", "পুরুষ বা মহিলা বেছে নিন।")
        code == "invalid_birth_date" -> ZaynI18n.t("Please enter a valid date of birth (DD / MM / YYYY).", "সঠিক জন্ম তারিখ লিখুন (DD / MM / YYYY)।")
        code == "invalid_email" || code == "invalid_input" -> ZaynI18n.t("Please check the email address.", "ইমেল ঠিকানাটি দেখে নিন।")
        // (v2.11.4) Server messages are English-only; map by
        // code to a local string instead of passing the raw
        // server text into a non-English UI.
        code == "invalid_code" -> ZaynI18n.t("Wrong or expired code", "ভুল বা মেয়াদ শেষ কোড")
        code == "too_many_attempts" -> ZaynI18n.t("Too many incorrect attempts. Please request a new code.", "অনেকবার ভুল চেষ্টা হয়েছে। নতুন কোড চান।")
        code == "email_failed" -> ZaynI18n.t("Could not send the code — try again", "কোড পাঠানো যায়নি — আবার চেষ্টা করুন")
        code == "email_rate_limited" || code == "rate_limited" -> ZaynI18n.t("Too many code requests. Please try again later.", "অনেকবার কোড চাওয়া হয়েছে — পরে আবার চেষ্টা করুন।")
        code == "email_config_error" || code == "server_misconfigured" ->
            ZaynI18n.t("The email service is not working right now — please try again later", "ইমেল সার্ভিস এখন কাজ করছে না — পরে আবার চেষ্টা করুন")
        status in 400..499 -> ZaynI18n.t("Something went wrong — please try again", "কিছু ভুল হয়েছে — আবার চেষ্টা করুন")
        else -> ZaynI18n.t("Could not reach the Zayn Play server — check your connection and try again.", "Zayn Play সার্ভারে পৌঁছানো যায়নি — ইন্টারনেট দেখে আবার চেষ্টা করুন।")
    }

    /** Updater manual-check error mapping (HTML:14165-14189, error-first:
     * a failed check is NEVER reported as "up to date"). */
    fun updateCheckError(error: String, bn: Boolean = false, retryAtMs: Long = 0L): String {
        // (v2.9.0) Honest retry time from the updater's persisted
        // backoff/Retry-After — never a bare "try later" when the
        // real retry moment is known. Numeric HH:mm local time,
        // no month names (single-language rule).
        val retrySuffix = if (retryAtMs > System.currentTimeMillis()) {
            val time = java.time.Instant.ofEpochMilli(retryAtMs)
                .atZone(java.time.ZoneId.systemDefault()).toLocalTime()
            val hhmm = "%02d:%02d".format(time.hour, time.minute)
            ZaynI18n.t(" — try again after \$hhmm", " — \$hhmm-এর পরে আবার চেষ্টা করুন", "hhmm" to (hhmm))
        } else ""
        return when (error) {
        "network_error" -> (ZaynI18n.t("Internet problem — please try again", "ইন্টারনেট সমস্যা — আবার চেষ্টা করুন")) + retrySuffix
        "rate_limited" -> (ZaynI18n.t("Too many tries — please try again later", "অনেকবার চেষ্টা হয়েছে — একটু পরে চেষ্টা করুন")) + retrySuffix
        "no_usable_asset", "update_manifest_not_found", "invalid_update_manifest" ->
            (ZaynI18n.t("Update info not found — please try again", "আপডেটের তথ্য পাওয়া যায়নি — আবার চেষ্টা করুন")) + retrySuffix
        // (v2.9.0) Fail-closed hash errors are named honestly:
        // the update exists but cannot be verified, so it is
        // never offered for install.
        "missing_apk_hash", "missing_zip_hash" ->
            ZaynI18n.t("Update verification info is missing — the update is not offered for safety, please try again later", "আপডেট যাচাইয়ের তথ্য নেই — নিরাপত্তার জন্য আপডেট দেওয়া হচ্ছে না, পরে আবার চেষ্টা করুন")
        // (whole-app audit W9-U-C) Installed versionCode unknown (0):
        // the check cannot say "up to date" — fail open, not silent.
        "unknown_installed_version" -> ZaynI18n.t("Installed version unknown — please try again", "ইনস্টল করা ভার্সন জানা যায়নি — আবার চেষ্টা করুন")
        else -> (ZaynI18n.t("Could not check for updates (\$error) — please try again", "আপডেট দেখা যায়নি (\$error) — আবার চেষ্টা করুন", "error" to (error))) + retrySuffix
        }
    }

    /** dlStateText (HTML:10828-10838). */
    fun downloadStateText(status: String, fileMissing: Boolean, bn: Boolean = false): String = when {
        fileMissing -> ZaynI18n.t("File missing", "ফাইল পাওয়া যাচ্ছে না")
        status == "done" -> ZaynI18n.t("Downloaded", "ডাউনলোড হয়েছে")
        status == "downloading" -> ZaynI18n.t("Downloading…", "ডাউনলোড হচ্ছে…")
        status == "queued" -> ZaynI18n.t("Queued", "অপেক্ষায় আছে")
        status == "paused" -> ZaynI18n.t("Paused", "থামানো আছে")
        status == "failed" -> ZaynI18n.t("Failed", "ব্যর্থ হয়েছে")
        else -> status
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0) return "—"
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return "%.1f KB".format(kb)
        val mb = kb / 1024.0
        if (mb < 1024) return "%.1f MB".format(mb)
        return "%.2f GB".format(mb / 1024.0)
    }

    /** ISO birth date -> DD/MM/YYYY (rProfile, HTML:13720-13723). */
    fun dobDisplay(iso: String): String {
        val p = iso.split("-")
        return if (p.size == 3) "${p[2]}/${p[1]}/${p[0]}" else iso
    }

    /** (v2.1.25 Fix 4) cloudLastBackup is written by AccountViewModel
     * cloudBackupNow as UTC `yyyy-MM-dd'T'HH:mm:ss'Z'` (e.g.
     * "2026-12-05T21:30:00Z") — the Profile "Last sync" and Updates &
     * Backup "Last cloud sync" rows showed that raw string. Format it
     * as a readable local date/time, numeric-only (DD/MM/YYYY, HH:mm)
     * so no month name can mix languages (strict single-language
     * rule). Unparseable input is returned unchanged — never blank,
     * never a crash. */
    fun lastSyncDisplay(iso: String): String {
        if (iso.isBlank()) return iso
        return try {
            val instant = java.time.Instant.parse(iso.trim())
            val local = instant.atZone(java.time.ZoneId.systemDefault())
            java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy, HH:mm", java.util.Locale.US).format(local)
        } catch (e: Exception) {
            iso
        }
    }

    /** DD/MM/YYYY -> ISO (zpAuthDobToIso, HTML:6651-6664). Returns "" when invalid.
     * (whole-app audit W9-L-D) Real calendar-date validation, mirroring
     * the server (cloud/worker.js isValidBirthDate): impossible dates
     * (31/02, 31/04, ...) and future dates are rejected, so the user
     * gets the error before the OTP request instead of a server 400. */
    /** (v2.1.48) Live DOB input formatting: keep digits only (max 8)
     * and insert "/" after DD and MM as the user types, so the field
     * always reads DD/MM/YYYY. Deleting works naturally — removing a
     * digit re-derives the slashes from the remaining digits. */
    fun formatDobInput(raw: String): String {
        val digits = raw.filter { it.isDigit() }.take(8)
        return when {
            digits.length <= 2 -> digits
            digits.length <= 4 -> digits.substring(0, 2) + "/" + digits.substring(2)
            else -> digits.substring(0, 2) + "/" + digits.substring(2, 4) + "/" + digits.substring(4)
        }
    }

    /** (v2.1.74 DOB cursor fix) Formatted text + mapped cursor.
     * Proven cause of the misplaced-year bug: the field was a
     * String-valued BasicTextField, so when formatDobInput
     * inserted "/" the text grew by one but Compose kept the
     * selection at the same NUMERIC offset — the cursor landed
     * BEFORE the digit just typed (type 1,2,3 -> "12/3" with the
     * cursor between "/" and "3"), and every following digit
     * inserted mid-field, scrambling the year. Mapping by digit
     * count keeps the cursor after the same digit, stepping over
     * an auto-inserted slash. */
    fun formatDobInputWithCursor(raw: String, cursor: Int): Pair<String, Int> {
        val safeCursor = cursor.coerceIn(0, raw.length)
        val digitsBefore = raw.substring(0, safeCursor).count { it.isDigit() }
            .coerceAtMost(8)
        val formatted = formatDobInput(raw)
        var seen = 0
        var offset = 0
        while (offset < formatted.length && seen < digitsBefore) {
            if (formatted[offset].isDigit()) seen++
            offset++
        }
        // Step over the auto slash right after DD / MM.
        if (offset < formatted.length && formatted[offset] == '/') offset++
        return formatted to offset
    }

    fun dobToIso(ddmmyyyy: String): String {
        // (v2.1.48) Also accept 8 bare digits (DDMMYYYY) so a value
        // that somehow bypassed the input formatter still validates.
        val bare = ddmmyyyy.trim().filter { it.isDigit() }
        val normalized = if (!ddmmyyyy.contains("/") && bare.length == 8) formatDobInput(bare) else ddmmyyyy
        val p = normalized.trim().split("/")
        if (p.size != 3) return ""
        val d = p[0].trim().padStart(2, '0')
        val m = p[1].trim().padStart(2, '0')
        val y = p[2].trim()
        if (d.length != 2 || m.length != 2 || y.length != 4) return ""
        val di = d.toIntOrNull() ?: return ""
        val mi = m.toIntOrNull() ?: return ""
        val yi = y.toIntOrNull() ?: return ""
        if (yi !in 1900..2100) return ""
        // LocalDate.of throws on impossible day/month combos (Feb 30/31,
        // Apr 31, month 13, ...) — that throw IS the validation.
        val date = try {
            java.time.LocalDate.of(yi, mi, di)
        } catch (e: java.time.DateTimeException) {
            return ""
        }
        if (date.isAfter(java.time.LocalDate.now())) return ""
        return "$y-$m-$d"
    }

    /** Mobile validation (zpAuthValidMobile, HTML:6646-6650): 7–15 digits.
     * (whole-app audit W9-L-C) The old check required the raw string to
     * be digits-only, so it rejected the exact format its own
     * placeholder shows ("+91 98765 43210"). Mirrors the server
     * (cloud/worker.js isValidMobileNumber): an optional leading `+`,
     * digits with spaces/hyphens, 7–15 digits total. The value is sent
     * as typed (trimmed) — the server stores it as sent. */
    fun validMobile(mobile: String): Boolean {
        val trimmed = mobile.trim()
        if (!Regex("^\\+?[0-9][0-9\\s-]*$").matches(trimmed)) return false
        val digits = trimmed.filter { it.isDigit() }
        return digits.length in 7..15
    }

    /** (whole-app audit W9-L-F) The old check accepted "a@." — anything
     * after `@` containing a `.`. Require a non-empty local part, exactly
     * one `@`, and a domain with a dot that is neither first nor last
     * (so "a@." and "a@.com" both fail), no spaces, length ≤ 254. */
    fun validEmail(email: String): Boolean {
        if (email.length > 254 || email.any { it.isWhitespace() }) return false
        val at = email.indexOf('@')
        if (at <= 0 || at != email.lastIndexOf('@')) return false
        val domain = email.substring(at + 1)
        if (domain.isEmpty()) return false
        val dot = domain.indexOf('.')
        if (dot <= 0 || dot == domain.length - 1) return false
        return true
    }
}
