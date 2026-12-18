package com.ledgerlog.finance.domain

import com.ledgerlog.finance.data.model.TransactionSource
import com.ledgerlog.finance.data.model.TransactionType
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

enum class StatementFormat {
    CAMT053_XML,
    MT940_SWIFT,
    OFX_QFX,
    CSV_BALTIC_EU,
    UNKNOWN
}

data class ParsedBankTransaction(
    val dateIso: String,
    val type: TransactionType,
    /** Exact non-negative minor units (cents). */
    val amountMinor: Long,
    val currency: String,
    val counterparty: String,
    val counterpartyIban: String,
    val reference: String,
    val suggestedCategoryId: String,
    val source: TransactionSource,
    val dedupHash: String
) {
    fun epochMs(): Long = runCatching {
        LocalDate.parse(dateIso).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    }.getOrDefault(System.currentTimeMillis())
}

data class BankImportResult(
    val format: StatementFormat,
    val statementIban: String,
    val transactions: List<ParsedBankTransaction>,
    val skippedRows: Int = 0,
    val warnings: List<String> = emptyList()
)

data class EpcSepaPayment(
    val version: String,
    val bic: String,
    val recipientName: String,
    val iban: String,
    val ibanChecksumValid: Boolean,
    /** Exact minor units in EUR (null if amount omitted in QR). */
    val amountMinor: Long?,
    val currency: String = "EUR",
    val purposeCode: String,
    val structuredReference: String,
    val unstructuredRemittance: String,
    val beneficiaryInfo: String
) {
    val bestReference: String
        get() = listOf(structuredReference, unstructuredRemittance, beneficiaryInfo)
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
}

/**
 * Pure-Kotlin Baltic/EU Bank Statement & EPC SEPA QR Importer (Zero Network, Zero Third-Party XML Libs):
 * - ISO 20022 CAMT.053 XML (Swedbank, SEB, Luminor, Citadele & EU banks) via XXE-proof pure-Kotlin XML parser
 * - SWIFT MT940 (:61: / :86:)
 * - OFX / QFX (<STMTTRN> SGML + XML)
 * - Smart Baltic/EU CSV (auto ';' vs ',' delimiter, RFC-4180 quotes, European decimal commas, EN/LV headers)
 * - Deterministic SHA-256 Transaction Deduplication Hash
 * - EPC SEPA QR (BCD\n002\n...) Decoder + ISO 13616 MOD-97 IBAN validator
 */
object BankImportEngine {

    private val isoDateRegex = Regex("""(\d{4})-(\d{2})-(\d{2})""")
    private val dotDateDmyRegex = Regex("""(\d{2})\.(\d{2})\.(\d{4})""")
    private val dotDateYmdRegex = Regex("""(\d{4})\.(\d{2})\.(\d{2})""")
    private val slashDateDmyRegex = Regex("""(\d{2})/(\d{2})/(\d{4})""")
    private val compactDateYmdRegex = Regex("""^(\d{4})(\d{2})(\d{2})""")

    fun computeDedupHash(
        dateIso: String,
        type: TransactionType,
        amountMinor: Long,
        currency: String,
        counterparty: String,
        reference: String
    ): String {
        val canonical = buildString {
            append(dateIso.trim())
            append('|')
            append(type.name)
            append('|')
            append(abs(amountMinor))
            append('|')
            append(currency.trim().uppercase(Locale.ROOT))
            append('|')
            append(normalizeForHash(counterparty))
            append('|')
            append(normalizeForHash(reference))
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    internal fun normalizeForHash(input: String): String {
        val lowered = input.trim().lowercase(Locale.ROOT)
        val sb = StringBuilder(lowered.length)
        var prevSpace = false
        for (ch in lowered) {
            if (ch.isLetterOrDigit()) {
                sb.append(ch)
                prevSpace = false
            } else if (!prevSpace && sb.isNotEmpty()) {
                sb.append(' ')
                prevSpace = true
            }
        }
        return sb.toString().trim()
    }

    fun parseAuto(rawContent: String, fileName: String = ""): BankImportResult {
        val cleaned = rawContent.removePrefix("\uFEFF").trim()
        if (cleaned.isEmpty()) {
            return BankImportResult(StatementFormat.UNKNOWN, "", emptyList(), warnings = listOf("Empty file"))
        }
        val lowerName = fileName.lowercase(Locale.ROOT)
        return when {
            cleaned.contains("<BkToCstmrStmt", ignoreCase = true) ||
                cleaned.contains("<Ntry", ignoreCase = true) ||
                (cleaned.startsWith("<") && cleaned.contains("camt.053", ignoreCase = true)) -> {
                parseCamt053(cleaned)
            }
            cleaned.contains("<STMTTRN>", ignoreCase = true) ||
                cleaned.contains("OFXHEADER:", ignoreCase = true) ||
                lowerName.endsWith(".ofx") || lowerName.endsWith(".qfx") -> {
                parseOfx(cleaned)
            }
            cleaned.contains(":61:") || cleaned.contains(":60F:") ||
                lowerName.endsWith(".sta") || lowerName.endsWith(".mt940") || lowerName.endsWith(".940") -> {
                parseMt940(cleaned)
            }
            else -> parseCsv(cleaned)
        }
    }

    // -------------------------------------------------------------------------
    // 1. ISO 20022 CAMT.053 XML Parser (Pure-Kotlin, XXE-proof, Namespace-safe)
    // -------------------------------------------------------------------------

    private data class XmlNode(
        val localName: String,
        val attrs: Map<String, String>,
        val children: MutableList<XmlNode> = mutableListOf(),
        val text: StringBuilder = StringBuilder()
    ) {
        fun firstChild(name: String): XmlNode? =
            children.firstOrNull { it.localName.equals(name, ignoreCase = true) }

        fun allChildren(name: String): List<XmlNode> =
            children.filter { it.localName.equals(name, ignoreCase = true) }

        fun findDescendant(vararg path: String): XmlNode? {
            var cur: XmlNode? = this
            for (seg in path) {
                cur = cur?.firstChild(seg) ?: return null
            }
            return cur
        }

        fun findAnyDescendant(name: String): XmlNode? {
            for (c in children) {
                if (c.localName.equals(name, ignoreCase = true)) return c
                val nested = c.findAnyDescendant(name)
                if (nested != null) return nested
            }
            return null
        }

        fun allDescendants(name: String): List<XmlNode> {
            val out = mutableListOf<XmlNode>()
            fun walk(n: XmlNode) {
                for (c in n.children) {
                    if (c.localName.equals(name, ignoreCase = true)) out.add(c)
                    walk(c)
                }
            }
            walk(this)
            return out
        }

        fun trimmedText(): String = text.toString().trim()
    }

    private fun parseXmlTree(xml: String): XmlNode? {
        val root = XmlNode("__root__", emptyMap())
        val stack = ArrayDeque<XmlNode>()
        stack.addLast(root)

        var i = 0
        val len = xml.length
        while (i < len) {
            val lt = xml.indexOf('<', i)
            if (lt < 0) {
                val tail = xml.substring(i)
                if (tail.isNotEmpty()) stack.last().text.append(unescapeXmlEntities(tail))
                break
            }
            if (lt > i) {
                val chunk = xml.substring(i, lt)
                stack.last().text.append(unescapeXmlEntities(chunk))
            }
            if (lt + 1 >= len) break

            // Processing instruction <?...?>
            if (xml.startsWith("<?", lt)) {
                val end = xml.indexOf("?>", lt + 2)
                if (end < 0) break
                i = end + 2
                continue
            }
            // Comment <!--...-->
            if (xml.startsWith("<!--", lt)) {
                val end = xml.indexOf("-->", lt + 4)
                if (end < 0) break
                i = end + 3
                continue
            }
            // CDATA <![CDATA[...]]>
            if (xml.startsWith("<![CDATA[", lt)) {
                val end = xml.indexOf("]]>", lt + 9)
                if (end < 0) break
                stack.last().text.append(xml.substring(lt + 9, end))
                i = end + 3
                continue
            }
            // DOCTYPE / entity declarations skipped safely (XXE-proof by construction)
            if (xml.startsWith("<!", lt)) {
                val end = xml.indexOf('>', lt + 2)
                if (end < 0) break
                i = end + 1
                continue
            }

            // Closing tag </...>
            if (xml[lt + 1] == '/') {
                val gt = xml.indexOf('>', lt + 2)
                if (gt < 0) break
                val rawTag = xml.substring(lt + 2, gt).trim()
                val local = rawTag.substringAfter(':', rawTag)
                while (stack.size > 1) {
                    val popped = stack.removeLast()
                    if (popped.localName.equals(local, ignoreCase = true)) break
                }
                i = gt + 1
                continue
            }

            // Opening / self-closing tag <tag attr="val">
            val gt = findTagEnd(xml, lt + 1)
            if (gt < 0) break
            val inside = xml.substring(lt + 1, gt).trim()
            val selfClosing = inside.endsWith("/")
            val tagBody = if (selfClosing) inside.dropLast(1).trim() else inside

            val firstSpace = tagBody.indexOfFirst { it.isWhitespace() }
            val rawName = if (firstSpace < 0) tagBody else tagBody.substring(0, firstSpace)
            val localName = rawName.substringAfter(':', rawName)
            val attrText = if (firstSpace < 0) "" else tagBody.substring(firstSpace + 1)
            val attrs = parseXmlAttributes(attrText)

            val node = XmlNode(localName = localName, attrs = attrs)
            stack.last().children.add(node)
            if (!selfClosing) {
                stack.addLast(node)
            }
            i = gt + 1
        }
        return root.children.firstOrNull()
    }

    private fun findTagEnd(xml: String, start: Int): Int {
        var inSingle = false
        var inDouble = false
        var i = start
        while (i < xml.length) {
            when (xml[i]) {
                '\'' -> if (!inDouble) inSingle = !inSingle
                '"' -> if (!inSingle) inDouble = !inDouble
                '>' -> if (!inSingle && !inDouble) return i
            }
            i++
        }
        return -1
    }

    private fun parseXmlAttributes(attrText: String): Map<String, String> {
        if (attrText.isBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        val regex = Regex("""([A-Za-z0-9_:\-\.]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
        for (m in regex.findAll(attrText)) {
            val key = m.groupValues[1].substringAfter(':', m.groupValues[1])
            val value = if (m.groups[2] != null) m.groupValues[2] else m.groupValues[3]
            map[key] = unescapeXmlEntities(value)
        }
        return map
    }

    private fun unescapeXmlEntities(s: String): String {
        if (!s.contains('&')) return s
        return s
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace(Regex("&#(\\d+);")) { m ->
                m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
            }
            .replace(Regex("&#x([0-9A-Fa-f]+);")) { m ->
                m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value
            }
    }

    fun parseCamt053(xml: String): BankImportResult {
        val doc = parseXmlTree(xml.removePrefix("\uFEFF"))
            ?: return BankImportResult(StatementFormat.CAMT053_XML, "", emptyList(), warnings = listOf("Invalid XML"))

        val stmt = doc.findAnyDescendant("Stmt") ?: doc
        val stmtIban = stmt.findDescendant("Acct", "Id", "IBAN")?.trimmedText().orEmpty()
        val entries = stmt.allDescendants("Ntry")
        val results = mutableListOf<ParsedBankTransaction>()
        var skipped = 0

        for (ntry in entries) {
            val ntryAmtNode = ntry.firstChild("Amt")
            val ntryCdtDbt = ntry.firstChild("CdtDbtInd")?.trimmedText()?.uppercase(Locale.ROOT).orEmpty()
            val bookingDateRaw = ntry.findDescendant("BookgDt", "Dt")?.trimmedText()
                ?: ntry.findDescendant("BookgDt", "DtTm")?.trimmedText()
                ?: ntry.findDescendant("ValDt", "Dt")?.trimmedText()
                ?: ntry.findDescendant("ValDt", "DtTm")?.trimmedText()
                ?: ""
            val dateIso = normalizeDateIso(bookingDateRaw)
            if (dateIso == null) {
                skipped++
                continue
            }

            val ntryRef = ntry.firstChild("AcctSvcrRef")?.trimmedText()
                ?.ifBlank { null }
                ?: ntry.firstChild("NtryRef")?.trimmedText().orEmpty()

            val txDtlsList = ntry.allDescendants("TxDtls")
            if (txDtlsList.size > 1 && txDtlsList.any { it.firstChild("Amt") != null || it.findDescendant("AmtDtls", "TxAmt", "Amt") != null }) {
                // Batch entry with multiple sub-transactions
                for (tx in txDtlsList) {
                    val txAmtNode = tx.firstChild("Amt") ?: tx.findDescendant("AmtDtls", "TxAmt", "Amt") ?: ntryAmtNode
                    val parsed = buildCamtTx(txAmtNode, tx.firstChild("CdtDbtInd")?.trimmedText() ?: ntryCdtDbt, dateIso, tx, ntryRef)
                    if (parsed != null) results.add(parsed) else skipped++
                }
            } else {
                val tx = txDtlsList.firstOrNull()
                val parsed = buildCamtTx(ntryAmtNode, ntryCdtDbt, dateIso, tx, ntryRef)
                if (parsed != null) results.add(parsed) else skipped++
            }
        }

        return BankImportResult(
            format = StatementFormat.CAMT053_XML,
            statementIban = stmtIban,
            transactions = results,
            skippedRows = skipped
        )
    }

    private fun buildCamtTx(
        amtNode: XmlNode?,
        cdtDbtInd: String,
        dateIso: String,
        txDtls: XmlNode?,
        fallbackRef: String
    ): ParsedBankTransaction? {
        val rawAmt = amtNode?.trimmedText().orEmpty()
        val parsedMinor = LedgerEngine.parseMajorToMinor(rawAmt) ?: return null
        val absMinor = abs(parsedMinor)
        if (absMinor == 0L) return null

        val currency = (amtNode?.attrs?.entries?.firstOrNull { it.key.equals("Ccy", ignoreCase = true) }?.value
            ?: "EUR").uppercase(Locale.ROOT)
        val type = when {
            cdtDbtInd.equals("CRDT", ignoreCase = true) -> TransactionType.INCOME
            cdtDbtInd.equals("DBIT", ignoreCase = true) -> TransactionType.EXPENSE
            parsedMinor < 0L -> TransactionType.EXPENSE
            else -> TransactionType.INCOME
        }

        val rltd = txDtls?.firstChild("RltdPties")
        val counterparty: String
        val counterpartyIban: String
        if (type == TransactionType.EXPENSE) {
            counterparty = rltd?.findDescendant("Cdtr", "Nm")?.trimmedText()?.ifBlank { null }
                ?: rltd?.findDescendant("UltmtCdtr", "Nm")?.trimmedText()?.ifBlank { null }
                ?: rltd?.findDescendant("Dbtr", "Nm")?.trimmedText()?.ifBlank { null }
                ?: ""
            counterpartyIban = rltd?.findDescendant("CdtrAcct", "Id", "IBAN")?.trimmedText().orEmpty()
        } else {
            counterparty = rltd?.findDescendant("Dbtr", "Nm")?.trimmedText()?.ifBlank { null }
                ?: rltd?.findDescendant("UltmtDbtr", "Nm")?.trimmedText()?.ifBlank { null }
                ?: rltd?.findDescendant("Cdtr", "Nm")?.trimmedText()?.ifBlank { null }
                ?: ""
            counterpartyIban = rltd?.findDescendant("DbtrAcct", "Id", "IBAN")?.trimmedText().orEmpty()
        }

        val ustrdList = txDtls?.firstChild("RmtInf")?.allChildren("Ustrd")
            ?.map { it.trimmedText() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        val strdRef = txDtls?.findDescendant("RmtInf", "Strd", "CdtrRefInf", "Ref")?.trimmedText().orEmpty()
        val endToEnd = txDtls?.findDescendant("Refs", "EndToEndId")?.trimmedText()
            ?.takeUnless { it.equals("NOTPROVIDED", ignoreCase = true) }
            .orEmpty()

        val reference = listOf(ustrdList.joinToString(" "), strdRef, fallbackRef, endToEnd)
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
        val effectiveMerchant = counterparty.ifBlank { reference.take(48).ifBlank { "Bank Entry" } }
        val category = suggestCategory(effectiveMerchant, reference, type)
        val hash = computeDedupHash(dateIso, type, absMinor, currency, effectiveMerchant, reference)

        return ParsedBankTransaction(
            dateIso = dateIso,
            type = type,
            amountMinor = absMinor,
            currency = currency,
            counterparty = effectiveMerchant,
            counterpartyIban = counterpartyIban,
            reference = reference,
            suggestedCategoryId = category,
            source = TransactionSource.IMPORT_CAMT053,
            dedupHash = hash
        )
    }

    // -------------------------------------------------------------------------
    // 2. SWIFT MT940 Parser (:25:, :60F:, :61:, :86:)
    // -------------------------------------------------------------------------

    private val mt940Line61Regex = Regex(
        """^(\d{6})(\d{4})?(R?[CD])([A-Z])?(\d+[,\.]\d{0,2})([A-Z0-9]{4})([^/\r\n]*)(?://([^\r\n]*))?"""
    )

    fun parseMt940(raw: String): BankImportResult {
        val lines = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace("\r", "\n").split('\n')
        var statementIban = ""
        var currency = "EUR"

        // Collect tag blocks preserving multi-line continuations
        val tags = mutableListOf<Pair<String, String>>()
        val tagHeaderRegex = Regex("""^:(\d{2}[A-Z]?):(.*)$""")
        for (line in lines) {
            val m = tagHeaderRegex.find(line)
            if (m != null) {
                tags.add(m.groupValues[1] to m.groupValues[2])
            } else if (tags.isNotEmpty() && line != "-") {
                val (prevTag, prevBody) = tags.removeAt(tags.lastIndex)
                tags.add(prevTag to (prevBody + "\n" + line))
            }
        }

        val transactions = mutableListOf<ParsedBankTransaction>()
        var skipped = 0
        var i = 0
        while (i < tags.size) {
            val (tag, body) = tags[i]
            when (tag) {
                "25" -> {
                    val cleaned = body.trim().substringBefore('/')
                    if (cleaned.length >= 12) statementIban = cleaned
                }
                "60F", "60M" -> {
                    val ccyMatch = Regex("""^[CD]\d{6}([A-Z]{3})""").find(body.trim())
                    if (ccyMatch != null) currency = ccyMatch.groupValues[1]
                }
                "61" -> {
                    val firstLine = body.lineSequence().firstOrNull()?.trim().orEmpty()
                    val m = mt940Line61Regex.find(firstLine)
                    val info86 = if (i + 1 < tags.size && tags[i + 1].first == "86") {
                        i++
                        tags[i].second.replace('\n', ' ').trim()
                    } else ""

                    if (m == null) {
                        skipped++
                        i++
                        continue
                    }

                    val yymmdd = m.groupValues[1]
                    val yy = yymmdd.substring(0, 2).toIntOrNull() ?: 26
                    val year = if (yy >= 70) 1900 + yy else 2000 + yy
                    val dateIso = "$year-${yymmdd.substring(2, 4)}-${yymmdd.substring(4, 6)}"
                    val validDate = normalizeDateIso(dateIso)
                    if (validDate == null) {
                        skipped++
                        i++
                        continue
                    }

                    val dcMark = m.groupValues[3]
                    val type = when (dcMark) {
                        "C", "RD" -> TransactionType.INCOME
                        else -> TransactionType.EXPENSE
                    }
                    val amtMinor = LedgerEngine.parseMajorToMinor(m.groupValues[5])?.let(::abs)
                    if (amtMinor == null || amtMinor == 0L) {
                        skipped++
                        i++
                        continue
                    }

                    val ref61 = m.groupValues[7].trim().ifBlank { m.groupValues[8].trim() }
                    val (merchant, iban, remi) = parseMt940Field86(info86, ref61)
                    val effectiveMerchant = merchant.ifBlank { remi.take(48).ifBlank { ref61.ifBlank { "MT940 Entry" } } }
                    val effectiveRef = remi.ifBlank { ref61 }
                    val category = suggestCategory(effectiveMerchant, effectiveRef, type)
                    val hash = computeDedupHash(validDate, type, amtMinor, currency, effectiveMerchant, effectiveRef)

                    transactions.add(
                        ParsedBankTransaction(
                            dateIso = validDate,
                            type = type,
                            amountMinor = amtMinor,
                            currency = currency,
                            counterparty = effectiveMerchant,
                            counterpartyIban = iban,
                            reference = effectiveRef,
                            suggestedCategoryId = category,
                            source = TransactionSource.IMPORT_MT940,
                            dedupHash = hash
                        )
                    )
                }
            }
            i++
        }

        return BankImportResult(
            format = StatementFormat.MT940_SWIFT,
            statementIban = statementIban,
            transactions = transactions,
            skippedRows = skipped
        )
    }

    private fun parseMt940Field86(info: String, fallbackRef: String): Triple<String, String, String> {
        if (info.isBlank()) return Triple("", "", fallbackRef)
        // Structured German/EU ?20..?33 subfields
        if (info.contains("?20") || info.contains("?32")) {
            val subRegex = Regex("""\?(\d{2})([^?]*)""")
            val subs = HashMap<String, String>()
            for (m in subRegex.findAll(info)) {
                subs[m.groupValues[1]] = m.groupValues[2].trim()
            }
            val merchant = listOfNotNull(subs["32"], subs["33"]).joinToString(" ").trim()
            val iban = subs["31"].orEmpty().trim()
            val remi = (20..29).mapNotNull { subs[it.toString()] }.joinToString(" ").trim()
            return Triple(merchant, iban, remi.ifBlank { fallbackRef })
        }
        // Slash-tagged SEPA /NAME/... /REMI/... /IBAN/...
        if (info.contains("/NAME/", ignoreCase = true) || info.contains("/REMI/", ignoreCase = true)) {
            fun extractSlash(key: String): String {
                val r = Regex("""/$key/([^/]+)""", RegexOption.IGNORE_CASE)
                return r.find(info)?.groupValues?.get(1)?.trim().orEmpty()
            }
            val merchant = extractSlash("NAME")
            val iban = extractSlash("IBAN")
            val remi = extractSlash("REMI").ifBlank { extractSlash("EREF") }
            return Triple(merchant, iban, remi.ifBlank { fallbackRef })
        }
        return Triple(info.take(60), "", info)
    }

    // -------------------------------------------------------------------------
    // 3. OFX / QFX Parser (<STMTTRN> blocks — handles both SGML 1.x & XML 2.x)
    // -------------------------------------------------------------------------

    fun parseOfx(raw: String): BankImportResult {
        val text = raw.removePrefix("\uFEFF")
        val currency = extractOfxTag(text, "CURDEF")?.uppercase(Locale.ROOT)?.ifBlank { "EUR" } ?: "EUR"
        val acctId = extractOfxTag(text, "ACCTID").orEmpty()

        val blockRegex = Regex("""<STMTTRN>(.*?)</STMTTRN>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val blocks = blockRegex.findAll(text).map { it.groupValues[1] }.toList()
        val transactions = mutableListOf<ParsedBankTransaction>()
        var skipped = 0

        for (block in blocks) {
            val dtPosted = extractOfxTag(block, "DTPOSTED").orEmpty()
            val dateIso = normalizeDateIso(dtPosted)
            val amtRaw = extractOfxTag(block, "TRNAMT").orEmpty()
            val signedMinor = LedgerEngine.parseMajorToMinor(amtRaw)
            if (dateIso == null || signedMinor == null || signedMinor == 0L) {
                skipped++
                continue
            }

            val trnType = extractOfxTag(block, "TRNTYPE")?.uppercase(Locale.ROOT).orEmpty()
            val type = when {
                signedMinor < 0L -> TransactionType.EXPENSE
                signedMinor > 0L -> TransactionType.INCOME
                trnType == "CREDIT" || trnType == "DEP" || trnType == "DIV" || trnType == "INT" -> TransactionType.INCOME
                else -> TransactionType.EXPENSE
            }
            val absMinor = abs(signedMinor)
            val name = extractOfxTag(block, "NAME").orEmpty().ifBlank { extractOfxTag(block, "PAYEE").orEmpty() }
            val memo = extractOfxTag(block, "MEMO").orEmpty()
            val fitId = extractOfxTag(block, "FITID").orEmpty()
            val merchant = name.ifBlank { memo.take(48).ifBlank { "OFX Transaction" } }
            val reference = listOf(memo, fitId).filter { it.isNotBlank() }.joinToString(" · ")
            val category = suggestCategory(merchant, reference, type)
            val hash = computeDedupHash(dateIso, type, absMinor, currency, merchant, reference)

            transactions.add(
                ParsedBankTransaction(
                    dateIso = dateIso,
                    type = type,
                    amountMinor = absMinor,
                    currency = currency,
                    counterparty = merchant,
                    counterpartyIban = "",
                    reference = reference,
                    suggestedCategoryId = category,
                    source = TransactionSource.IMPORT_OFX,
                    dedupHash = hash
                )
            )
        }

        return BankImportResult(
            format = StatementFormat.OFX_QFX,
            statementIban = acctId,
            transactions = transactions,
            skippedRows = skipped
        )
    }

    private fun extractOfxTag(block: String, tag: String): String? {
        val xmlMatch = Regex("""<$tag>(.*?)</$tag>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(block)
        if (xmlMatch != null) return unescapeXmlEntities(xmlMatch.groupValues[1].trim())
        val sgmlMatch = Regex("""<$tag>([^\r\n<]+)""", RegexOption.IGNORE_CASE).find(block)
        return sgmlMatch?.groupValues?.get(1)?.trim()?.let(::unescapeXmlEntities)
    }

    // -------------------------------------------------------------------------
    // 4. Smart Baltic/EU CSV Parser (Swedbank, SEB, Luminor, Citadele, Revolut, Wise)
    // -------------------------------------------------------------------------

    fun parseCsv(raw: String): BankImportResult {
        val cleaned = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace("\r", "\n")
        val lines = cleaned.split('\n').filter { it.isNotBlank() }
        if (lines.size < 2) {
            return BankImportResult(StatementFormat.CSV_BALTIC_EU, "", emptyList(), warnings = listOf("Too few CSV rows"))
        }

        val delimiter = detectCsvDelimiter(lines.take(8))
        val parsedRows = lines.map { splitCsvLine(it, delimiter) }

        // Locate header row within first 6 lines
        var headerIdx = -1
        for (idx in 0 until minOf(6, parsedRows.size)) {
            val cols = parsedRows[idx].map { it.trim().lowercase(Locale.ROOT) }
            val hasDate = cols.any { matchesAny(it, DATE_HEADERS) }
            val hasAmt = cols.any { matchesAny(it, AMOUNT_HEADERS) || matchesAny(it, DEBIT_HEADERS) || matchesAny(it, CREDIT_HEADERS) }
            if (hasDate && hasAmt) {
                headerIdx = idx
                break
            }
        }
        if (headerIdx < 0) {
            return BankImportResult(StatementFormat.CSV_BALTIC_EU, "", emptyList(), warnings = listOf("CSV header not recognized"))
        }

        val headers = parsedRows[headerIdx].map { it.trim().lowercase(Locale.ROOT) }
        val dateCol = headers.indexOfFirst { matchesAny(it, DATE_HEADERS) }
        val amountCol = headers.indexOfFirst { matchesAny(it, AMOUNT_HEADERS) }
        val debitCol = headers.indexOfFirst { matchesAny(it, DEBIT_HEADERS) }
        val creditCol = headers.indexOfFirst { matchesAny(it, CREDIT_HEADERS) }
        val dkCol = headers.indexOfFirst { matchesAny(it, DK_HEADERS) }
        val currencyCol = headers.indexOfFirst { matchesAny(it, CURRENCY_HEADERS) }
        val merchantCol = headers.indexOfFirst { matchesAny(it, MERCHANT_HEADERS) }
        val refCol = headers.indexOfFirst { matchesAny(it, REFERENCE_HEADERS) }
        val ibanCol = headers.indexOfFirst { matchesAny(it, IBAN_HEADERS) }

        val transactions = mutableListOf<ParsedBankTransaction>()
        var skipped = 0

        for (r in (headerIdx + 1) until parsedRows.size) {
            val row = parsedRows[r]
            val dateRaw = row.getOrNull(dateCol)?.trim().orEmpty()
            val dateIso = normalizeDateIso(dateRaw)
            if (dateIso == null) {
                skipped++
                continue
            }

            // Skip Swedbank/SEB summary rows ("Sākuma atlikums", "Beigu atlikums", "Apgrozījums", "Opening balance")
            val rowJoinedLower = row.joinToString(" ").lowercase(Locale.ROOT)
            if (SUMMARY_ROW_MARKERS.any { rowJoinedLower.contains(it) }) {
                skipped++
                continue
            }

            var signedMinor: Long? = null
            if (amountCol >= 0) {
                val parsed = LedgerEngine.parseMajorToMinor(row.getOrNull(amountCol).orEmpty())
                if (parsed != null && parsed != 0L) {
                    val dkVal = if (dkCol >= 0) row.getOrNull(dkCol)?.trim()?.uppercase(Locale.ROOT).orEmpty() else ""
                    signedMinor = when {
                        dkVal == "D" || dkVal == "DEBIT" || dkVal == "DBIT" -> -abs(parsed)
                        dkVal == "K" || dkVal == "C" || dkVal == "CREDIT" || dkVal == "CRDT" -> abs(parsed)
                        else -> parsed
                    }
                }
            }
            if (signedMinor == null && (debitCol >= 0 || creditCol >= 0)) {
                val deb = if (debitCol >= 0) LedgerEngine.parseMajorToMinor(row.getOrNull(debitCol).orEmpty()) else null
                val crd = if (creditCol >= 0) LedgerEngine.parseMajorToMinor(row.getOrNull(creditCol).orEmpty()) else null
                signedMinor = when {
                    deb != null && deb != 0L -> -abs(deb)
                    crd != null && crd != 0L -> abs(crd)
                    else -> null
                }
            }

            if (signedMinor == null || signedMinor == 0L) {
                skipped++
                continue
            }

            val type = if (signedMinor < 0L) TransactionType.EXPENSE else TransactionType.INCOME
            val absMinor = abs(signedMinor)
            val currency = row.getOrNull(currencyCol)?.trim()?.uppercase(Locale.ROOT)
                ?.takeIf { it.length == 3 && it.all(Char::isLetter) }
                ?: "EUR"
            val rawMerchant = row.getOrNull(merchantCol)?.trim().orEmpty()
            val rawRef = if (refCol >= 0 && refCol != merchantCol) row.getOrNull(refCol)?.trim().orEmpty() else ""
            val rawIban = row.getOrNull(ibanCol)?.trim().orEmpty()
            val merchant = rawMerchant.ifBlank { rawRef.take(48).ifBlank { "CSV Entry" } }
            val reference = rawRef.ifBlank { rawMerchant }
            val category = suggestCategory(merchant, reference, type)
            val hash = computeDedupHash(dateIso, type, absMinor, currency, merchant, reference)

            transactions.add(
                ParsedBankTransaction(
                    dateIso = dateIso,
                    type = type,
                    amountMinor = absMinor,
                    currency = currency,
                    counterparty = merchant,
                    counterpartyIban = rawIban,
                    reference = reference,
                    suggestedCategoryId = category,
                    source = TransactionSource.IMPORT_CSV,
                    dedupHash = hash
                )
            )
        }

        return BankImportResult(
            format = StatementFormat.CSV_BALTIC_EU,
            statementIban = "",
            transactions = transactions,
            skippedRows = skipped
        )
    }

    internal fun detectCsvDelimiter(sampleLines: List<String>): Char {
        var semis = 0
        var commas = 0
        var tabs = 0
        for (line in sampleLines) {
            var inQuotes = false
            for (c in line) {
                when {
                    c == '"' -> inQuotes = !inQuotes
                    !inQuotes && c == ';' -> semis++
                    !inQuotes && c == ',' -> commas++
                    !inQuotes && c == '\t' -> tabs++
                }
            }
        }
        return when {
            semis >= commas && semis >= tabs && semis > 0 -> ';'
            tabs > commas && tabs > semis -> '\t'
            else -> ','
        }
    }

    internal fun splitCsvLine(line: String, delimiter: Char): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == delimiter && !inQuotes -> {
                    out.add(cur.toString().trim())
                    cur.setLength(0)
                }
                else -> cur.append(ch)
            }
            i++
        }
        out.add(cur.toString().trim())
        return out
    }

    private fun matchesAny(header: String, candidates: Set<String>): Boolean =
        candidates.any { header == it || header.contains(it) }

    private val DATE_HEADERS = setOf(
        "date", "datums", "started date", "completed date", "booking date",
        "value date", "transaction date", "darījuma datums", "maksājuma datums", "created on"
    )
    private val AMOUNT_HEADERS = setOf("amount", "summa", "total", "darījuma summa", "source amount", "target amount")
    private val DEBIT_HEADERS = setOf("debit", "debits", "outflow", "izmaksas")
    private val CREDIT_HEADERS = setOf("credit", "kredīts", "inflow", "iemaksas")
    private val DK_HEADERS = setOf("d/k", "d/c", "c/d", "debit/credit", "debits/kredīts")
    private val CURRENCY_HEADERS = setOf("currency", "valūta", "ccy", "source currency")
    private val MERCHANT_HEADERS = setOf(
        "beneficiary", "counterparty", "saņēmējs", "maksātājs", "saņēmējs/maksātājs",
        "description", "apraksts", "merchant", "name", "nosaukums", "partner", "payee"
    )
    private val REFERENCE_HEADERS = setOf(
        "details", "payment details", "maksājuma mērķis", "mērķis", "reference",
        "papildinformācija", "memo", "archive code", "arhīva kods", "info"
    )
    private val IBAN_HEADERS = setOf("iban", "saņēmēja konts", "counterparty account", "konta numurs")
    private val SUMMARY_ROW_MARKERS = listOf(
        "sākuma atlikums", "beigu atlikums", "apgrozījums", "opening balance", "closing balance", "turnover"
    )

    // -------------------------------------------------------------------------
    // 5. EPC SEPA QR (BCD\n002\n...) Parser + ISO 13616 MOD-97 IBAN Validator
    // -------------------------------------------------------------------------

    fun parseEpcSepaQr(payload: String): EpcSepaPayment? {
        val raw = payload.removePrefix("\uFEFF").replace("\r\n", "\n").replace("\r", "\n").trim()
        val lines = raw.split('\n')
        if (lines.size < 7) return null

        val serviceTag = lines[0].trim()
        val version = lines[1].trim()
        val identification = lines[3].trim()
        if (serviceTag != "BCD" || (version != "001" && version != "002") || identification != "SCT") {
            return null
        }

        val bic = lines[4].trim().uppercase(Locale.ROOT)
        val recipient = lines[5].trim()
        val iban = lines[6].trim().replace(" ", "").uppercase(Locale.ROOT)
        if (recipient.isBlank() || iban.length < 15) return null

        val rawAmt = lines.getOrNull(7)?.trim().orEmpty()
        var currency = "EUR"
        val amountMinor = if (rawAmt.isNotBlank()) {
            val m = Regex("""^([A-Z]{3})(\d+(?:[.,]\d{1,2})?)$""").find(rawAmt.uppercase(Locale.ROOT))
                ?: return null
            currency = m.groupValues[1]
            LedgerEngine.parseMajorToMinor(m.groupValues[2])?.takeIf { it > 0L } ?: return null
        } else null

        val purpose = lines.getOrNull(8)?.trim().orEmpty()
        val structuredRef = lines.getOrNull(9)?.trim().orEmpty()
        val unstructuredRemi = lines.getOrNull(10)?.trim().orEmpty()
        val info = lines.getOrNull(11)?.trim().orEmpty()

        return EpcSepaPayment(
            version = version,
            bic = bic,
            recipientName = recipient,
            iban = iban,
            ibanChecksumValid = isValidIban(iban),
            amountMinor = amountMinor,
            currency = currency,
            purposeCode = purpose,
            structuredReference = structuredRef,
            unstructuredRemittance = unstructuredRemi,
            beneficiaryInfo = info
        )
    }

    /**
     * ISO 13616 IBAN MOD-97 checksum validation (exact BigInteger arithmetic).
     */
    fun isValidIban(rawIban: String): Boolean {
        val iban = rawIban.replace(" ", "").uppercase(Locale.ROOT)
        if (iban.length !in 15..34) return false
        if (!iban[0].isLetter() || !iban[1].isLetter() || !iban[2].isDigit() || !iban[3].isDigit()) return false
        if (!iban.all { it.isLetterOrDigit() }) return false

        val rearranged = iban.substring(4) + iban.substring(0, 4)
        val numeric = StringBuilder(rearranged.length * 2)
        for (ch in rearranged) {
            if (ch.isDigit()) {
                numeric.append(ch)
            } else {
                numeric.append((ch - 'A' + 10).toString())
            }
        }
        return BigInteger(numeric.toString()).mod(BigInteger.valueOf(97L)) == BigInteger.ONE
    }

    // -------------------------------------------------------------------------
    // 6. Date Normalizer & Smart Baltic/EU Merchant Categorizer
    // -------------------------------------------------------------------------

    fun normalizeDateIso(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty()) return null

        isoDateRegex.find(s)?.let { m ->
            return validateDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }
        dotDateDmyRegex.find(s)?.let { m ->
            return validateDate(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
        }
        dotDateYmdRegex.find(s)?.let { m ->
            return validateDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }
        slashDateDmyRegex.find(s)?.let { m ->
            return validateDate(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
        }
        compactDateYmdRegex.find(s)?.let { m ->
            return validateDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }
        return null
    }

    private fun validateDate(y: Int, m: Int, d: Int): String? {
        if (y !in 1970..2100 || m !in 1..12 || d !in 1..31) return null
        return runCatching {
            LocalDate.of(y, m, d).format(DateTimeFormatter.ISO_LOCAL_DATE)
        }.getOrNull()
    }

    fun suggestCategory(merchant: String, reference: String, type: TransactionType): String {
        if (type == TransactionType.TRANSFER) return "transfer"
        val hay = "${merchant.lowercase(Locale.ROOT)} ${reference.lowercase(Locale.ROOT)}"

        if (type == TransactionType.INCOME) {
            return when {
                hay.containsAny("alga", "salary", "payroll", "darba samaksa") -> "salary"
                hay.containsAny("dividend", "dividende", "procenti", "interest", "coupon") -> "dividends"
                hay.containsAny("freelance", "rēķins", "invoice", "bonus", "prēmija") -> "freelance"
                else -> "other_income"
            }
        }

        return when {
            hay.containsAny("rimi", "maxima", "lidl", "elvi", "top!", "barbora", "mego", "sky ", "citrus", "grocery", "supermarket", "pārtika") -> "groceries"
            hay.containsAny("wolt", "bolt food", "lido", "rocket bean", "caffeine", "costa", "narvesen", "hesburger", "mcdonald", "cafe", "coffee", "restor", "bistro", "pizza") -> "dining"
            hay.containsAny("namu pārvald", "īre", "rent", "hipotēk", "mortgage", "dzīvokl") -> "housing"
            hay.containsAny("latvenergo", "elektrum", "latvijas gāze", "rīgas ūdens", "rīgas siltums", "tet ", "lmt", "tele2", "bite", "elektrīb", "komunāl", "utility") -> "utilities"
            hay.containsAny("circle k", "neste", "virši", "viada", "bolt", "uber", "mobilly", "rīgas satiksme", "vivi", "vilciens", "airbaltic", "parking", "degviel") -> "transport"
            hay.containsAny("spotify", "netflix", "youtube", "icloud", "apple.com/bill", "google one", "chatgpt", "openai", "github", "myfitness", "disney", "hbo", "patreon", "subscription", "abonement") -> "subscriptions"
            hay.containsAny("apotheka", "benu", "euroaptieka", "mēness aptieka", "aptieka", "pharmacy", "klīnika", "veselības", "ars ", "zobārst", "dental") -> "health"
            hay.containsAny("ikea", "depo", "senukai", "k-rauta", "amazon", "zalando", "hm ", "zara", "rd electronics", "euronics", "220.lv", "1a.lv") -> "shopping"
            hay.containsAny("booking.com", "airbnb", "ryanair", "lufthansa", "hotel", "viesnīc", "flight") -> "travel"
            hay.containsAny("forum cinemas", "apollo kino", "steam", "playstation", "bilesuserviss", "biļešu", "cinema", "teātr") -> "entertainment"
            hay.containsAny("coursera", "udemy", "universit", "grāmat", "jānis roze", "zvaigzne") -> "education"
            else -> "other_expense"
        }
    }

    private fun String.containsAny(vararg needles: String): Boolean =
        needles.any { this.contains(it) }
}
