package com.typefree.ime.ime.clipboard

import com.typefree.ime.data.ClipboardEntry
import com.typefree.ime.i18n.AppLang
import com.typefree.ime.i18n.AppStrings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ClipboardFilterTab(val label: String) {
    ALL("全部"),
    PINNED("📌 常用"),
    SMART("✨ 提取")
}

enum class SmartClipKind(val badgePrefix: String) {
    OTP_CODE("🔢 验证码"),
    PICKUP_CODE("📦 取件码"),
    TRACKING_NUMBER("🚚 快递单号"),
    URL("🔗 链接"),
    PHONE("📱 号码"),
    EMAIL("✉️ 邮箱"),
    ADDRESS("📍 地址");

    fun localizedBadgePrefix(lang: AppLang): String = when (this) {
        OTP_CODE -> AppStrings.pick(lang, "🔢 验证码", "🔢 OTP", "🔢 驗證碼")
        PICKUP_CODE -> AppStrings.pick(lang, "📦 取件码", "📦 Pickup", "📦 取件碼")
        TRACKING_NUMBER -> AppStrings.pick(lang, "🚚 快递单号", "🚚 Tracking", "🚚 快遞單號")
        URL -> AppStrings.pick(lang, "🔗 链接", "🔗 Link", "🔗 連結")
        PHONE -> AppStrings.pick(lang, "📱 号码", "📱 Phone", "📱 號碼")
        EMAIL -> AppStrings.pick(lang, "✉️ 邮箱", "✉️ Email", "✉️ 信箱")
        ADDRESS -> AppStrings.pick(lang, "📍 地址", "📍 Address", "📍 地址")
    }
}

data class SmartClipExtraction(
    val kind: SmartClipKind,
    val extractedValue: String,
    val chipLabel: String
)

/**
 * Pure Kotlin smart entity extractor & formatter for the built-in IME Clipboard Manager (v3.0 Smart Clipboard 2.0).
 * Recognizes verification codes (OTP), Cainiao/Fengchao pickup codes (including hyphenated shelf codes like 3-2-1048),
 * express tracking numbers (SF/JD/YT/ZTO/JT), URLs, emails, phone numbers, and shipping addresses inside copied text
 * so users can paste individual entities or the full text in a single tap.
 */
object ClipboardSmartExtractor {

    private val OTP_KEYWORDS_REGEX = Regex(
        "(验证码|校验码|动态码|确认码|授权码|安全码|verification|passcode|otp|auth\\s*code|login\\s*code)",
        RegexOption.IGNORE_CASE
    )
    private val PICKUP_KEYWORDS_REGEX = Regex(
        "(取件码|提货码|取货码|菜鸟驿站|丰巢|妈妈驿站|兔喜|快宝|快递柜|丰巢柜|驿站|凭码|请凭)",
        RegexOption.IGNORE_CASE
    )
    // Hyphenated shelf pickup codes: e.g. 3-2-1048, A05-2019, 12-4088, B2-1-809
    private val HYPHENATED_PICKUP_REGEX = Regex(
        "(?<![A-Za-z0-9\\-])([A-Za-z0-9]{1,4}(?:-[A-Za-z0-9]{1,6}){1,2})(?![A-Za-z0-9\\-])"
    )
    // Alphanumeric or 4-8 digit cabinet pickup code: e.g. 425666, A2048, 884216
    private val CABINET_PICKUP_REGEX = Regex(
        "(?:取件码|提货码|取货码|凭码|请凭)[:：\\s]*([A-Za-z]?\\d{4,8}|\\d{4,8})(?!\\d)"
    )
    private val OTP_CANDIDATE_REGEX = Regex("(?<!\\d)(\\d{4,8})(?!\\d)")

    // Express tracking numbers: SF (顺丰), JD (京东), YT (圆通), JT (极兔), EMS, or explicit 单号 context
    private val EXPLICIT_CARRIER_TRACKING_REGEX = Regex(
        "(?<![A-Za-z0-9])(SF\\d{12,15}|JD[A-Z0-9]{11,15}|YT\\d{13,15}|JT\\d{13,15}|E[A-Z]\\d{9}CN)(?![A-Za-z0-9])",
        RegexOption.IGNORE_CASE
    )
    private val CONTEXT_TRACKING_REGEX = Regex(
        "(?:快递单号|运单号|物流单号|单号|中通|韵达|申通|圆通|顺丰|京东快递|极兔|邮政)[:：\\s]*([A-Za-z0-9]{10,20})"
    )

    private val URL_REGEX = Regex("https?://[^\\s<>\"'，。！？；：）】\\]]+", RegexOption.IGNORE_CASE)
    private val EMAIL_REGEX = Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}")
    private val CN_MOBILE_REGEX = Regex("(?<!\\d)(?:\\+?86[-\\s]?)?(1[3-9]\\d[-\\s]?\\d{4}[-\\s]?\\d{4})(?!\\d)")

    private val ADDRESS_HINT_REGEX = Regex("(收货地址|收件地址|详细地址|寄件地址|地址[:：]|收件人|联系电话|手机[:：])")
    private val CN_ADDRESS_SEGMENT_REGEX = Regex(
        "((?:北京|上海|天津|重庆|[\\u4e00-\\u9fa5]{2,5}(?:省|自治区|特别行政区))?[\\u4e00-\\u9fa5]{2,7}(?:市|州|盟|区|县)[\\u4e00-\\u9fa50-9A-Za-z\\-号弄幢栋单元室楼层路街巷道院村镇乡大厦广场中心苑园城湾]{4,45})"
    )

    private val WHITESPACE_REGEX = Regex("\\s+")
    private val DATE_LIKE_REGEX = Regex("^20\\d{2}-\\d{1,2}-\\d{1,2}$")

    private const val MAX_EXTRACT_SCAN_CHARS = 2_000
    private const val MAX_CACHE_ENTRIES = 512

    private data class ExtractionCacheKey(
        val lang: AppLang,
        val text: String
    )

    private val cacheLock = Any()
    private val extractionCache = object : LinkedHashMap<ExtractionCacheKey, List<SmartClipExtraction>>(
        64,
        0.75f,
        true
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<ExtractionCacheKey, List<SmartClipExtraction>>?
        ): Boolean = size > MAX_CACHE_ENTRIES
    }

    private val monthDayFormatter: ThreadLocal<SimpleDateFormat> = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MM-dd", Locale.US)
    }

    internal fun clearCacheForTest() {
        synchronized(cacheLock) {
            extractionCache.clear()
        }
    }

    /**
     * Extracts all distinct actionable entities from [rawText] in priority order.
     * Results are bounded-LRU cached by `(lang, trimmedText)` so repeated clipboard opens
     * and card compositions stay O(1) on the UI thread.
     */
    fun extractAll(rawText: String, lang: AppLang = AppLang.ZH_CN): List<SmartClipExtraction> {
        val trimmed = rawText.trim()
        if (trimmed.length < 4) return emptyList()

        val key = ExtractionCacheKey(lang, trimmed)
        synchronized(cacheLock) {
            extractionCache[key]?.let { return it }
        }

        val computed = computeExtractAll(trimmed, lang)
        synchronized(cacheLock) {
            extractionCache[key] = computed
        }
        return computed
    }

    private fun computeExtractAll(trimmed: String, lang: AppLang): List<SmartClipExtraction> {
        val scanText = if (trimmed.length > MAX_EXTRACT_SCAN_CHARS) {
            trimmed.substring(0, MAX_EXTRACT_SCAN_CHARS)
        } else {
            trimmed
        }

        var hasDigit = false
        var hasAt = false
        var hasOne = false
        for (i in 0 until scanText.length) {
            val ch = scanText[i]
            if (ch in '0'..'9') {
                hasDigit = true
                if (ch == '1') hasOne = true
            } else if (ch == '@') {
                hasAt = true
            }
        }
        val hasUrlScheme = scanText.contains("://")

        val results = mutableListOf<SmartClipExtraction>()
        val seenValues = mutableSetOf<String>()
        val pickupPrefix = AppStrings.pick(lang, "📦 取件码", "📦 Pickup", "📦 取件碼")
        val otpPrefix = AppStrings.pick(lang, "🔢 仅填", "🔢 Code", "🔢 僅填")
        val trackPrefix = AppStrings.pick(lang, "🚚 单号", "🚚 Track", "🚚 單號")

        fun addUnique(kind: SmartClipKind, value: String, chipLabel: String) {
            val clean = value.trim()
            if (clean.isNotEmpty() && seenValues.add(clean)) {
                results.add(
                    SmartClipExtraction(
                        kind = kind,
                        extractedValue = clean,
                        chipLabel = chipLabel
                    )
                )
            }
        }

        // 1. Express / Cabinet Pickup Codes (Cainiao 3-2-1048, Fengchao 425666, etc.)
        if (hasDigit && PICKUP_KEYWORDS_REGEX.containsMatchIn(scanText)) {
            HYPHENATED_PICKUP_REGEX.findAll(scanText).forEach { matchResult ->
                val candidate = matchResult.groupValues[1]
                // Must contain at least one digit and not look like a date (2026-11-10)
                val looksLikeDate = DATE_LIKE_REGEX.matches(candidate)
                if (candidate.any { it.isDigit() } && !looksLikeDate) {
                    addUnique(
                        kind = SmartClipKind.PICKUP_CODE,
                        value = candidate,
                        chipLabel = "$pickupPrefix $candidate"
                    )
                }
            }
            CABINET_PICKUP_REGEX.findAll(scanText).forEach { matchResult ->
                val candidate = matchResult.groupValues[1]
                if (candidate.isNotBlank()) {
                    addUnique(
                        kind = SmartClipKind.PICKUP_CODE,
                        value = candidate,
                        chipLabel = "$pickupPrefix $candidate"
                    )
                }
            }
            if (results.none { it.kind == SmartClipKind.PICKUP_CODE }) {
                val fallbackDigitCode = OTP_CANDIDATE_REGEX.findAll(scanText)
                    .map { it.groupValues[1] }
                    .firstOrNull { candidate ->
                        !(candidate.length == 4 && candidate.toIntOrNull() in 2020..2035)
                    }
                if (fallbackDigitCode != null) {
                    addUnique(
                        kind = SmartClipKind.PICKUP_CODE,
                        value = fallbackDigitCode,
                        chipLabel = "$pickupPrefix $fallbackDigitCode"
                    )
                }
            }
        }

        // 2. Verification Code (OTP 4-8 digits when message contains OTP context keywords)
        if (hasDigit && OTP_KEYWORDS_REGEX.containsMatchIn(scanText)) {
            val match = OTP_CANDIDATE_REGEX.findAll(scanText)
                .map { it.groupValues[1] }
                .firstOrNull { candidate ->
                    // Avoid matching 4-digit current years like 2024..2030 when a real 6-digit code follows
                    !(candidate.length == 4 && candidate.toIntOrNull() in 2020..2035) &&
                        !seenValues.contains(candidate)
                }
            if (match != null) {
                addUnique(
                    kind = SmartClipKind.OTP_CODE,
                    value = match,
                    chipLabel = "$otpPrefix $match"
                )
            }
        }

        // 3. Express Tracking Numbers (SF/JD/YT/JT/EMS or explicit context)
        if (hasDigit && scanText.length >= 12) {
            EXPLICIT_CARRIER_TRACKING_REGEX.findAll(scanText).forEach { matchResult ->
                val tracking = matchResult.groupValues[1].uppercase(Locale.US)
                val shortLabel = if (tracking.length > 12) tracking.take(10) + "…" else tracking
                addUnique(
                    kind = SmartClipKind.TRACKING_NUMBER,
                    value = tracking,
                    chipLabel = "$trackPrefix $shortLabel"
                )
            }
            CONTEXT_TRACKING_REGEX.findAll(scanText).forEach { matchResult ->
                val tracking = matchResult.groupValues[1]
                // Avoid mistaking 11-digit mobile numbers for tracking numbers
                val isPhone = tracking.length == 11 && tracking.startsWith("1") && tracking.all { it.isDigit() }
                if (!isPhone && tracking.count { it.isDigit() } >= 8) {
                    val shortLabel = if (tracking.length > 12) tracking.take(10) + "…" else tracking
                    addUnique(
                        kind = SmartClipKind.TRACKING_NUMBER,
                        value = tracking,
                        chipLabel = "$trackPrefix $shortLabel"
                    )
                }
            }
        }

        // 4. HTTP / HTTPS URLs
        if (hasUrlScheme) {
            URL_REGEX.findAll(scanText).forEach { matchResult ->
                val url = matchResult.value.trimEnd('.', ',', ';', ')', ']', '，', '。', '！', '？', '；', '：', '）', '】')
                if (url.length >= 10) {
                    val host = url.removePrefix("https://").removePrefix("http://").substringBefore('/')
                    val shortHost = if (host.length > 16) host.take(15) + "…" else host
                    addUnique(
                        kind = SmartClipKind.URL,
                        value = url,
                        chipLabel = "🔗 $shortHost"
                    )
                }
            }
        }

        // 5. Email Addresses
        if (hasAt) {
            EMAIL_REGEX.findAll(scanText).forEach { matchResult ->
                val email = matchResult.value
                val shortEmail = if (email.length > 18) email.take(17) + "…" else email
                addUnique(
                    kind = SmartClipKind.EMAIL,
                    value = email,
                    chipLabel = "✉️ $shortEmail"
                )
            }
        }

        // 6. Mobile Phone Numbers
        if (hasOne && scanText.length >= 11) {
            CN_MOBILE_REGEX.findAll(scanText).forEach { matchResult ->
                val rawPhone = matchResult.groupValues.getOrNull(1).orEmpty()
                val digitsOnly = rawPhone.filter { it.isDigit() }
                if (digitsOnly.length == 11) {
                    addUnique(
                        kind = SmartClipKind.PHONE,
                        value = digitsOnly,
                        chipLabel = "📱 $digitsOnly"
                    )
                }
            }
        }

        // 7. Recipient / Shipping Address (extracted when embedded in multi-field contact/shipping info)
        if (scanText.length >= 10) {
            val hasPhoneOrHint = results.any { it.kind == SmartClipKind.PHONE } ||
                ADDRESS_HINT_REGEX.containsMatchIn(scanText)
            if (hasPhoneOrHint) {
                CN_ADDRESS_SEGMENT_REGEX.find(scanText)?.groupValues?.getOrNull(1)?.let { addr ->
                    val cleanAddr = addr.trim()
                    if (cleanAddr.length >= 8 && cleanAddr != trimmed) {
                        val shortAddr = if (cleanAddr.length > 12) cleanAddr.take(11) + "…" else cleanAddr
                        addUnique(
                            kind = SmartClipKind.ADDRESS,
                            value = cleanAddr,
                            chipLabel = "📍 $shortAddr"
                        )
                    }
                }
            }
        }

        return if (results.isEmpty()) emptyList() else results
    }

    /**
     * Extracts the highest-priority actionable token from [rawText], or null if none is present.
     */
    fun extractPrimary(rawText: String, lang: AppLang = AppLang.ZH_CN): SmartClipExtraction? {
        return extractAll(rawText, lang).firstOrNull()
    }

    /**
     * Returns the exact smart item count immediately if every item in [items] is already cached
     * (zero regex execution), or `null` when background warming is still needed.
     */
    fun peekCachedSmartCount(items: List<ClipboardEntry>, lang: AppLang = AppLang.ZH_CN): Int? {
        if (items.isEmpty()) return 0
        var count = 0
        synchronized(cacheLock) {
            for (item in items) {
                val trimmed = item.text.trim()
                if (trimmed.length < 4) continue
                val cached = extractionCache[ExtractionCacheKey(lang, trimmed)] ?: return null
                if (cached.isNotEmpty()) count++
            }
        }
        return count
    }

    /**
     * Non-blocking count of items already known to have smart extractions in cache.
     */
    fun peekPartialCachedSmartCount(items: List<ClipboardEntry>, lang: AppLang = AppLang.ZH_CN): Int {
        if (items.isEmpty()) return 0
        var count = 0
        synchronized(cacheLock) {
            for (item in items) {
                val trimmed = item.text.trim()
                if (trimmed.length < 4) continue
                val cached = extractionCache[ExtractionCacheKey(lang, trimmed)]
                if (!cached.isNullOrEmpty()) count++
            }
        }
        return count
    }

    /**
     * Computes exact smart-item count across [items] while warming the LRU cache.
     * Intended to be called on `Dispatchers.Default` on cold opens.
     */
    fun countSmartItems(items: List<ClipboardEntry>, lang: AppLang = AppLang.ZH_CN): Int {
        var count = 0
        for (item in items) {
            if (extractPrimary(item.text, lang) != null) {
                count++
            }
        }
        return count
    }

    /**
     * Filters [items] according to the active [ClipboardFilterTab].
     */
    fun filterItems(
        items: List<ClipboardEntry>,
        tab: ClipboardFilterTab,
        hidePinnedInAll: Boolean = false,
        lang: AppLang = AppLang.ZH_CN
    ): List<ClipboardEntry> {
        return when (tab) {
            ClipboardFilterTab.ALL -> if (hidePinnedInAll) items.filterNot { it.isPinned } else items
            ClipboardFilterTab.PINNED -> items.filter { it.isPinned }
            ClipboardFilterTab.SMART -> items.filter { extractPrimary(it.text, lang) != null }
        }
    }

    /**
     * Builds a bounded multi-line preview for a clipboard card (max 3 displayed lines)
     * without splitting or shaping entire multi-kilobyte clipboard texts on the UI thread.
     */
    fun formatCardBodyPreview(
        rawText: String,
        maxChars: Int = 220,
        maxLines: Int = 4
    ): String {
        val len = rawText.length
        if (len == 0) return ""
        val sb = StringBuilder(minOf(len, maxChars + 8))
        var lineCount = 0
        var i = 0
        while (i < len && lineCount < maxLines && sb.length < maxChars) {
            while (i < len && (rawText[i] == '\r' || rawText[i] == '\n')) {
                i++
            }
            if (i >= len) break
            var lineEnd = i
            val scanLimit = minOf(len, i + (maxChars - sb.length) + 64)
            while (lineEnd < scanLimit && rawText[lineEnd] != '\r' && rawText[lineEnd] != '\n') {
                lineEnd++
            }
            var trimmedStart = i
            if (lineCount == 0) {
                while (trimmedStart < lineEnd && rawText[trimmedStart].isWhitespace()) {
                    trimmedStart++
                }
            }
            var trimmedEnd = lineEnd
            while (trimmedEnd > trimmedStart && rawText[trimmedEnd - 1].isWhitespace()) {
                trimmedEnd--
            }
            if (trimmedEnd > trimmedStart) {
                if (sb.isNotEmpty()) sb.append('\n')
                val remaining = maxChars - sb.length
                val sliceLen = minOf(trimmedEnd - trimmedStart, remaining)
                sb.append(rawText, trimmedStart, trimmedStart + sliceLen)
                lineCount++
            }
            // Advance past the remainder of this physical line if truncated mid-line
            i = lineEnd
            while (i < len && rawText[i] != '\r' && rawText[i] != '\n') {
                i++
            }
        }
        return sb.toString()
    }

    /**
     * Formats compact single-line preview for top-bar suggestion capsules.
     */
    fun formatSingleLinePreview(text: String, maxChars: Int = 12): String {
        val clean = text.trim().replace(WHITESPACE_REGEX, " ")
        if (clean.length <= maxChars) return clean
        return clean.take(maxChars.coerceAtLeast(1)).trimEnd() + "…"
    }

    /**
     * Formats human-friendly relative timestamp (`刚刚`, `5分钟前`, `2小时前`, `MM-dd`).
     */
    fun formatRelativeTime(
        timestampMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        lang: AppLang = AppLang.ZH_CN
    ): String {
        val diffSec = ((nowMs - timestampMs).coerceAtLeast(0L)) / 1000L
        return when {
            diffSec < 45L -> AppStrings.pick(lang, "刚刚", "Just now", "剛剛")
            diffSec < 3600L -> {
                val m = diffSec / 60L
                AppStrings.pick(lang, "${m}分钟前", "${m}m ago", "${m}分鐘前")
            }
            diffSec < 86_400L -> {
                val h = diffSec / 3600L
                AppStrings.pick(lang, "${h}小时前", "${h}h ago", "${h}小時前")
            }
            diffSec < 172_800L -> AppStrings.pick(lang, "昨天", "Yesterday", "昨天")
            else -> monthDayFormatter.get()?.format(Date(timestampMs))
                ?: SimpleDateFormat("MM-dd", Locale.US).format(Date(timestampMs))
        }
    }
}
