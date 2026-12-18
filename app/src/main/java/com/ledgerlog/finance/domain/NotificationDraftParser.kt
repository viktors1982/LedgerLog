package com.ledgerlog.finance.domain

import com.ledgerlog.finance.data.local.PendingDraftEntity
import com.ledgerlog.finance.data.model.DraftStatus
import com.ledgerlog.finance.data.model.TransactionType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Pure-Kotlin On-Device Bank Push Notification Draft Parser (Zero Network, EN + LV).
 *
 * Watches strictly allowlisted Baltic/EU banking & wallet packages when the user
 * explicitly opts in via Android Notification Access Settings, extracts transaction drafts
 * (amount, currency, merchant, direction), and rejects OTP/Smart-ID/balance-only/declined alerts.
 */
object NotificationDraftParser {

    val KNOWN_BANK_PACKAGES: Map<String, String> = linkedMapOf(
        "com.swedbank.mobile" to "Swedbank",
        "lv.swedbank.mobile" to "Swedbank LV",
        "ee.swedbank.mobile" to "Swedbank EE",
        "lt.swedbank.mobile" to "Swedbank LT",
        "lv.seb.android.bank" to "SEB LV",
        "lv.seb.mobile" to "SEB LV",
        "ee.seb.android.bank" to "SEB EE",
        "lt.seb.android.bank" to "SEB LT",
        "com.seb.mobile" to "SEB",
        "com.seb.baltics" to "SEB",
        "com.luminor.mobile" to "Luminor",
        "lv.luminor.mobile" to "Luminor LV",
        "com.luminor.baltics" to "Luminor",
        "com.dnb.mobile" to "Luminor",
        "lv.citadele.app" to "Citadele",
        "lv.citadele.mobile" to "Citadele",
        "com.citadele.mobile" to "Citadele",
        "com.revolut.revolut" to "Revolut",
        "com.transferwise.android" to "Wise",
        "com.google.android.apps.walletnfcrel" to "Google Wallet",
        "de.number26.android" to "N26",
        "com.paypal.android.p2pmobile" to "PayPal",
        "lt.lemonlabs.android.paysera" to "Paysera",
        "lv.indexo.bank" to "INDEXO Bank",
        "com.imaginecurve.curve.prd" to "Curve"
    )

    fun isSupportedBankPackage(packageName: String): Boolean =
        KNOWN_BANK_PACKAGES.containsKey(packageName.trim().lowercase(Locale.ROOT))

    fun sourceLabelFor(packageName: String): String =
        KNOWN_BANK_PACKAGES[packageName.trim().lowercase(Locale.ROOT)] ?: packageName

    private val OTP_OR_SECURITY_MARKERS = listOf(
        "otp", "one-time", "verification code", "security code", "auth code", "authorization code",
        "confirm login", "login attempt", "sign in", "3d secure", "3ds", "smart-id", "smart id",
        "apstiprinājuma kods", "drošības kods", "autorizācijas kods", "verifikācijas kods",
        "vienreizējais kods", "pieslēgšanās", "apstipriniet maksājumu", "apstiprināt maksājumu",
        "apstipriniet darījumu", "autorizējiet", "nospiediet, lai apstiprinātu",
        "confirm payment", "confirm your purchase", "approve payment", "tap to approve",
        "passcode", "pin code", "pin kods", "parole", "password"
    )

    private val DECLINED_MARKERS = listOf(
        "declined", "failed", "rejected", "cancelled", "canceled", "insufficient funds",
        "noraidīts", "neizdevās", "atcelts", "nepietiek līdzekļu", "bloķēta karte", "card blocked"
    )

    private val BALANCE_CLAUSE_REGEX = Regex(
        """(?is)(?:pieejamais\s+atlikums|konta\s+atlikums|atlikums|available\s+balance|current\s+balance|balance\s*:).*$"""
    )

    private val INCOME_MARKERS = listOf(
        "ienākoš", "ieskaitīt", "saņemts", "saņēmāt", "alga", "pārskaitījums no",
        "received", "incoming", "credited", "deposited", "refund", "atmaksa", "cashback",
        "you got", "sent you", "paid you"
    )

    private val EXPENSE_MARKERS = listOf(
        "maksājums", "darījums", "pirkums", "norakstīt", "izmaksa", "karte", "iztērēts",
        "spent", "paid", "payment", "purchase", "charged", "debited", "card payment",
        "withdrawal", "with visa", "with mastercard", "ar visa", "ar mastercard", "google pay"
    )

    // Unified grouped/plain decimal pattern handling "1,250.00", "1.250,50", "1 250,00", "14.85", "23,90"
    private const val NUM_BODY =
        """(?:\d{1,3}(?:[ ,]\d{3})+(?:\.\d{1,2})?|\d{1,3}(?:[ .]\d{3})+(?:,\d{1,2})?|\d+(?:[.,]\d{1,2})?)"""

    // Matches: "€1.250,50", "-€12.50", "$1,250.00", "£15.00"
    private val AMOUNT_SYMBOL_BEFORE = Regex("""([+\-−])?\s*([€$£])\s*($NUM_BODY)(?!\d)""")

    // Matches: "-14.85 EUR", "+1 250,00 EUR", "1,250.00 USD", "150,00 zł", "19,45 €", "120,50 kr"
    private val AMOUNT_CODE_OR_SYMBOL_AFTER = Regex(
        """([+\-−])?\s*(?<![\d.,])($NUM_BODY)(?!\d)\s*(EUR|USD|GBP|PLN|SEK|CHF|€|\$|£|zł|kr)(?!\p{L})""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Parses a bank/wallet notification into a [PendingDraftEntity], or returns null
     * if the notification is an OTP code, balance-only alert, declined payment, or unrecognized.
     */
    fun parse(
        packageName: String,
        title: String,
        text: String,
        bigText: String = "",
        timestampMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        allowUnknownPackage: Boolean = false
    ): PendingDraftEntity? {
        val pkg = packageName.trim().lowercase(Locale.ROOT)
        if (!allowUnknownPackage && !isSupportedBankPackage(pkg)) return null

        val body = bigText.trim().ifBlank { text.trim() }
            .replace('\u00A0', ' ')
            .replace('\u202F', ' ')
        val cleanTitle = title.trim().replace('\u00A0', ' ').replace('\u202F', ' ')
        val combined = listOf(cleanTitle, body).filter { it.isNotBlank() }.joinToString(" — ")
        if (combined.isBlank()) return null

        val lowerFull = combined.lowercase(Locale.ROOT)

        // 1. Reject OTP / Smart-ID / verification / declined notifications immediately
        if (OTP_OR_SECURITY_MARKERS.any { lowerFull.contains(it) }) return null
        if (DECLINED_MARKERS.any { lowerFull.contains(it) }) return null

        // 2. Strip trailing "Available balance: ..." / "Pieejamais atlikums: ..." clause so we never parse balance as spend!
        val primaryBody = BALANCE_CLAUSE_REGEX.replace(body, "").trim()
        val primaryCombined = BALANCE_CLAUSE_REGEX.replace(combined, "").trim()
        if (primaryCombined.isBlank()) return null

        // 3. Reject balance-only alerts (mentions balance, has no payment/income verb and no +/- sign)
        val hasBalanceWord = lowerFull.contains("atlikums") || lowerFull.contains("balance")
        val hasTxVerb = INCOME_MARKERS.any { primaryCombined.lowercase(Locale.ROOT).contains(it) } ||
            EXPENSE_MARKERS.any { primaryCombined.lowercase(Locale.ROOT).contains(it) } ||
            pkg == "com.google.android.apps.walletnfcrel"
        val hasExplicitSign = Regex("""(^|[\s:(\[])[+\-−]\s*[€$£]?\d""").containsMatchIn(primaryCombined)
        if (hasBalanceWord && !hasTxVerb && !hasExplicitSign) return null

        // 4. Extract exact amount & currency from primary (balance-stripped) text
        val extractedFromBody = extractAmountAndCurrency(primaryBody)
        val extracted = extractedFromBody ?: extractAmountAndCurrency(primaryCombined) ?: return null
        val matchRangeInBody = if (extractedFromBody != null) extracted.range else IntRange.EMPTY

        val (signChar, amountMinor, currency, _) = extracted
        if (amountMinor <= 0L) return null

        // 5. Determine direction (INCOME vs EXPENSE)
        val primaryLower = primaryCombined.lowercase(Locale.ROOT)
        val isIncome = when {
            signChar == '+' -> true
            signChar == '-' || signChar == '−' -> false
            INCOME_MARKERS.any { primaryLower.contains(it) } && !primaryLower.contains("maksājums ar karti") -> true
            else -> false
        }
        val type = if (isIncome) TransactionType.INCOME else TransactionType.EXPENSE

        // 6. Extract clean merchant / counterparty
        val merchant = extractMerchant(
            packageName = pkg,
            title = title.trim(),
            primaryBody = primaryBody,
            matchRange = matchRangeInBody,
            isIncome = isIncome
        )

        val dateIso = Instant.ofEpochMilli(timestampMs).atZone(zoneId).toLocalDate()
            .format(DateTimeFormatter.ISO_LOCAL_DATE)
        val categoryId = BankImportEngine.suggestCategory(merchant, primaryCombined, type)
        val dedupKey = BankImportEngine.computeDedupHash(
            dateIso = dateIso,
            type = type,
            amountMinor = amountMinor,
            currency = currency,
            counterparty = "$pkg:$merchant",
            reference = ""
        )

        return PendingDraftEntity(
            packageName = pkg,
            sourceLabel = sourceLabelFor(pkg),
            type = type,
            amountMinor = amountMinor,
            currency = currency,
            merchant = merchant,
            suggestedCategoryId = categoryId,
            dateIso = dateIso,
            timestampMs = timestampMs,
            rawText = combined.take(280),
            dedupKey = dedupKey,
            status = DraftStatus.PENDING
        )
    }

    private data class AmountMatch(
        val signChar: Char?,
        val amountMinor: Long,
        val currency: String,
        val range: IntRange
    )

    private fun extractAmountAndCurrency(text: String): AmountMatch? {
        if (text.isBlank()) return null
        val candidates = ArrayList<AmountMatch>(2)

        AMOUNT_SYMBOL_BEFORE.find(text)?.let { m ->
            val sign = m.groupValues[1].firstOrNull()
            val cur = normalizeCurrencyToken(m.groupValues[2])
            val minor = LedgerEngine.parseMajorToMinor(m.groupValues[3])?.let(::abs)
            if (minor != null && minor > 0L) {
                candidates.add(AmountMatch(sign, minor, cur, m.range))
            }
        }
        AMOUNT_CODE_OR_SYMBOL_AFTER.find(text)?.let { m ->
            val sign = m.groupValues[1].firstOrNull()
            val minor = LedgerEngine.parseMajorToMinor(m.groupValues[2])?.let(::abs)
            val cur = normalizeCurrencyToken(m.groupValues[3])
            if (minor != null && minor > 0L) {
                candidates.add(AmountMatch(sign, minor, cur, m.range))
            }
        }
        // Prefer the earliest amount occurring in the notification body (primary transaction amount)
        return candidates.minByOrNull { it.range.first }
    }

    private fun normalizeCurrencyToken(token: String): String = when (token.trim().uppercase(Locale.ROOT)) {
        "€", "EUR" -> "EUR"
        "$", "USD" -> "USD"
        "£", "GBP" -> "GBP"
        "ZŁ", "PLN" -> "PLN"
        "KR", "SEK" -> "SEK"
        "CHF" -> "CHF"
        else -> "EUR"
    }

    private fun extractMerchant(
        packageName: String,
        title: String,
        primaryBody: String,
        matchRange: IntRange,
        isIncome: Boolean
    ): String {
        // Google Wallet: title IS almost always the exact merchant ("Rimi Hyper", "Circle K")
        val genericTitles = setOf(
            "swedbank", "seb", "seb lv", "luminor", "citadele", "revolut", "wise", "google wallet",
            "google pay", "payment", "maksājums", "darījums", "card payment", "kartes maksājums",
            "ienākošais maksājums", "incoming payment", "money received", "transaction"
        )
        if (packageName == "com.google.android.apps.walletnfcrel" &&
            title.isNotBlank() &&
            title.lowercase(Locale.ROOT) !in genericTitles
        ) {
            return cleanMerchant(title)
        }

        // Pattern 1: "... at <Merchant>" / "... to <Merchant>" / "... from <Merchant>" / "... no <Sender>"
        // Preserves dots inside domains ("Apple.com/bill", "Amazon.de"), stops at sentence boundary ". " or ",;\n"
        val prepPatterns = if (isIncome) {
            listOf(
                Regex("""(?i)\b(?:from|no)\s+((?:[^,\n;]|\.(?!\s|$)){2,60}?)(?=\.\s|\.$|,|;|\n|$)"""),
                Regex("""(?i)(?:EUR|USD|GBP|PLN|SEK|CHF|€|\$|£|zł|kr)\s*[,:\-–]\s*((?:[^\n;]|\.(?!\s|$)){2,60}?)(?=\.\s|\.$|;|\n|$)""")
            )
        } else {
            listOf(
                Regex("""(?i)\b(?:at|to|pie|uz)\s+((?:[^,\n;]|\.(?!\s|$)){2,60}?)(?=\.\s|\.$|,|;|\n|$)"""),
                Regex("""(?i)(?:EUR|USD|GBP|PLN|SEK|CHF|€|\$|£|zł|kr)\s*[,:\-–]\s*((?:[^\n;]|\.(?!\s|$)){2,60}?)(?=\.\s|\.$|;|\n|$)""")
            )
        }

        for (p in prepPatterns) {
            p.find(primaryBody)?.let { m ->
                val rawCand = m.groupValues[1]
                    .replace(Regex("""(?i)\s*[+\-−]?\s*[€$£]?\d[\d\s.,]*(?:EUR|USD|GBP|PLN|SEK|CHF|€|\$|£|zł|kr)?$"""), "")
                    .trim()
                val candidate = cleanMerchant(rawCand)
                if (candidate.length >= 2 && !candidate.startsWith("card ", ignoreCase = true)) {
                    return candidate
                }
            }
        }

        // Pattern 2: Trailing merchant right after currency ("Darījums ar karti 23,90 EUR MAXIMA XX Rīga")
        if (!matchRange.isEmpty() && matchRange.last + 1 < primaryBody.length) {
            val afterAmount = primaryBody.substring(matchRange.last + 1).trim()
                .removePrefix(",")
                .removePrefix("-")
                .removePrefix(":")
                .trim()
            val cleaned = cleanMerchant(
                afterAmount
                    .replace(Regex("""(?i)\b(?:with|ar)\s+(?:visa|mastercard|card|karti).*$"""), "")
                    .trim()
            )
            if (cleaned.length >= 2) return cleaned
        }

        // Pattern 2b: Merchant BEFORE amount ("Netflix charged you €11.99", "Rimi Hyper: -14.85 EUR")
        if (!matchRange.isEmpty() && matchRange.first > 2) {
            val beforeAmount = primaryBody.substring(0, matchRange.first)
                .replace(
                    Regex(
                        """(?i)\b(?:charged\s+you|billed\s+you|paid\s+you|sent\s+you|you\s+spent|you\s+paid|you\s+received|spent|paid|payment|purchase|card\s+payment|maksājums(?:\s+ar\s+karti)?|darījums(?:\s+ar\s+karti)?|ienākošais\s+maksājums|pirkums(?:\s+ar\s+karti)?)\b.*$"""
                    ),
                    ""
                )
                .trim()
            val cleaned = cleanMerchant(beforeAmount)
            if (cleaned.length >= 2 && cleaned.lowercase(Locale.ROOT) !in genericTitles) {
                return cleaned
            }
        }

        // Pattern 3: Non-generic notification title
        if (title.isNotBlank() && title.lowercase(Locale.ROOT) !in genericTitles) {
            return cleanMerchant(title)
        }

        return sourceLabelFor(packageName)
    }

    private fun cleanMerchant(raw: String): String {
        return raw
            .replace(Regex("""\s+"""), " ")
            .trim(' ', ',', '.', ':', '-', '–', '—', '"', '\'')
            .take(64)
            .ifBlank { "Bank Draft" }
    }
}
