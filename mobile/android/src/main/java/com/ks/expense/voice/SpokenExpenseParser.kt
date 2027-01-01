package com.ks.expense.voice

import com.ks.expense.data.AccountEntity
import com.ks.expense.data.Category
import com.ks.expense.data.CategoryKind
import com.ks.expense.data.DefaultAccount
import com.ks.expense.ledger.AccountType
import com.ks.expense.ledger.SplitMode
import com.ks.expense.ledger.TxType
import com.ks.expense.transactions.Money
import java.math.BigDecimal

/** Seam matching `ks-core`'s `SpokenNumberNormalizer` once Track 3A merges into the submodule pin. */
fun interface SpokenNumberNormalizer {
    fun normalize(text: String): String
}

/** Structured draft extracted offline from an EN/HI/Hinglish spoken phrase in `< 2 ms`. */
data class ParsedVoiceDraft(
    val txType: TxType,
    val amountMinor: Long?,
    val currency: String,
    val categoryId: Long?,
    val accountId: String?,
    val targetAccountId: String?,
    /** Matched `PERSON_IOU` account IDs when the phrase asks to split a bill. */
    val splitParticipants: List<String> = emptyList(),
    val splitWithMe: Boolean = true,
    val splitMode: SplitMode? = null,
    /** Spoken friend names not yet saved in `accounts` (lets UI offer inline `+ Add "<Name>"`). */
    val unresolvedNames: List<String> = emptyList(),
    val note: String,
    val rawTranscript: String,
    val confidence: Float,
)

/**
 * Local EN/HI/Hinglish spoken numeral normalizer (ready to be replaced by `ks-core` `SpokenNumberNormalizer`).
 * Converts Devanagari digits (`०..९`), shorthand (`1.5k`), and common Hindi/Hinglish/English number words.
 */
object LocalSpokenNumberNormalizer : SpokenNumberNormalizer {
    private val DEVANAGARI_DIGITS = mapOf(
        '०' to '0', '१' to '1', '२' to '2', '३' to '3', '४' to '4',
        '५' to '5', '६' to '6', '७' to '7', '८' to '8', '९' to '9',
    )

    private val MULTI_WORD_PHRASES = listOf(
        "डेढ़ सौ" to "150", "डेढ सौ" to "150", "dedh sau" to "150",
        "ढाई सौ" to "250", "dhai sau" to "250",
        "साढ़े तीन सौ" to "350", "साढे तीन सौ" to "350",
        "डेढ़ हज़ार" to "1500", "डेढ़ हजार" to "1500", "dedh hazar" to "1500",
        "ढाई हज़ार" to "2500", "ढाई हजार" to "2500", "dhai hazar" to "2500",
        "एक सौ" to "100", "दो सौ" to "200", "तीन सौ" to "300", "चार सौ" to "400",
        "पांच सौ" to "500", "पाँच सौ" to "500", "छह सौ" to "600", "सात सौ" to "700",
        "आठ सौ" to "800", "नौ सौ" to "900",
        "do sau" to "200", "teen sau" to "300", "char sau" to "400", "paanch sau" to "500", "panch sau" to "500",
        "ek hazar" to "1000", "do hazar" to "2000", "paanch hazar" to "5000", "das hazar" to "10000",
    )

    private val WORD_NUMBERS = mapOf(
        // Hindi
        "दस" to 10L, "बीस" to 20L, "तीस" to 30L, "चालीस" to 40L, "पचास" to 50L,
        "साठ" to 60L, "सत्तर" to 70L, "अस्सी" to 80L, "नब्बे" to 90L, "सौ" to 100L,
        "पंद्रह" to 15L, "पच्चीस" to 25L, "पैंतीस" to 35L, "पैंतालीस" to 45L,
        "हज़ार" to 1000L, "हजार" to 1000L, "लाख" to 100_000L,
        // Hinglish
        "das" to 10L, "bees" to 20L, "tees" to 30L, "chalis" to 40L, "chalees" to 40L,
        "pachas" to 50L, "saath" to 60L, "sattar" to 70L, "assi" to 80L, "nabbe" to 90L,
        "sau" to 100L, "hazar" to 1000L, "hazaar" to 1000L, "lakh" to 100_000L,
        // English
        "ten" to 10L, "fifteen" to 15L, "twenty" to 20L, "thirty" to 30L, "forty" to 40L,
        "fifty" to 50L, "sixty" to 60L, "seventy" to 70L, "eighty" to 80L, "ninety" to 90L,
        "hundred" to 100L, "thousand" to 1000L,
    )

    private val SHORTHAND_K = Regex("""(?<![\p{L}\d])(\d+(?:\.\d+)?)\s*[kK](?![\p{L}\d])""")

    override fun normalize(text: String): String {
        val asciiDigits = buildString(text.length) {
            for (c in text) append(DEVANAGARI_DIGITS[c] ?: c)
        }
        var out = asciiDigits
        for ((phrase, digits) in MULTI_WORD_PHRASES) {
            out = out.replace(phrase, digits, ignoreCase = true)
        }
        out = SHORTHAND_K.replace(out) { match ->
            val bd = match.groupValues[1].toBigDecimalOrNull() ?: return@replace match.value
            bd.multiply(BigDecimal(1000)).stripTrailingZeros().toPlainString()
        }
        // Replace standalone word numbers and scale multipliers (`50 hazar` -> `50000`).
        val tokens = out.split(Regex("\\s+")).filter { it.isNotEmpty() }.toMutableList()
        for (i in tokens.indices) {
            val clean = tokens[i].lowercase().trim(',', '.', '₹')
            WORD_NUMBERS[clean]?.let { num ->
                tokens[i] = num.toString()
            }
        }
        val combined = mutableListOf<String>()
        var i = 0
        while (i < tokens.size) {
            val cur = tokens[i].toLongOrNull()
            val next = tokens.getOrNull(i + 1)?.toLongOrNull()
            if (cur != null && next != null && (next == 100L || next == 1000L || next == 100_000L) && cur < next) {
                combined += (cur * next).toString()
                i += 2
            } else {
                combined += tokens[i]
                i++
            }
        }
        return combined.joinToString(" ")
    }
}

/**
 * Offline EN/HI/Hinglish expense, income, transfer, card-bill, IOU, and split parser (Spec 94 §4).
 * Zero network, zero regex backtracking bombs, runs in `< 2 ms`.
 */
object SpokenExpenseParser {
    private const val MAX_INPUT_CHARS = 500
    // Grouped branch requires at least one comma so plain multi-digit amounts like "1200" or "85000" never truncate at 3 digits.
    private val AMOUNT_TOKEN = Regex("""₹?\s*(\d{1,3}(?:,\d{2,3})+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)(?!\d)""")
    private val SPLIT_KEYWORDS = listOf("split with", "split between", "split", "बांटो", "बांट", "हिस्सा", "baant")
    private val INCOME_KEYWORDS = listOf("salary", "freelance", "dividend", "interest", "received salary", "वेतन", "सैलरी", "कमाई", "बोनस", "bonus", "refunded")
    private val CARD_BILL_KEYWORDS = listOf("card bill", "credit card bill", "bill payment", "कार्ड बिल", "बिल भरा")
    private val TRANSFER_KEYWORDS = listOf("transfer", "moved", "ट्रांसफर", "भेजे खाते")
    private val IOU_REPAID_KEYWORDS = listOf("wapas", "returned", "repaid", "वापस", "लौटाया", "दिए वापस")
    private val IOU_BORROWED_KEYWORDS = listOf("borrowed", "liya", "लिया", "से उधार")
    private val IOU_LENT_KEYWORDS = listOf("udhaar", "udhar", "lent", "loan", "उधार", "दिया", "ko ")
    private val CASH_KEYWORDS = listOf("cash", "नकद", "नगद", "कैश", "nakad")
    private val CARD_KEYWORDS = listOf("card", "credit", "cc", "कार्ड")
    private val STOP_WORDS = setOf("with", "and", "or", "ke", "saath", "me", "for", "bill", "split", "between", "rs", "rupees", "rupaye", "inr", "card", "credit", "to", "from", "se", "ko", "on", "via", "paid", "by", "aur", "और")

    private val CATEGORY_HINTS: Map<String, List<String>> = mapOf(
        "food" to listOf("tea", "chai", "coffee", "dinner", "lunch", "breakfast", "food", "snack", "biryani", "pizza", "swiggy", "zomato", "चाय", "खाना", "नाश्ता", "दोपहर", "रात का खाना", "कॉफी"),
        "transport" to listOf("uber", "ola", "auto", "cab", "metro", "bus", "train", "petrol", "fuel", "diesel", "ऑटो", "कैब", "मेट्रो", "बस", "पेट्रोल", "ट्रेन"),
        "shopping" to listOf("amazon", "flipkart", "myntra", "clothes", "shoes", "shopping", "शॉपिंग", "कपड़े"),
        "bills" to listOf("electricity", "water", "wifi", "internet", "broadband", "recharge", "rent", "mobile", "बिजली", "किराया", "रिचार्ज"),
        "health" to listOf("medicine", "doctor", "hospital", "pharmacy", "medical", "दवाई", "डॉक्टर", "अस्पताल"),
        "entertainment" to listOf("movie", "netflix", "hotstar", "spotify", "concert", "game", "फिल्म", "मूवी"),
        "salary" to listOf("salary", "वेतन", "सैलरी", "paycheck"),
        "freelance" to listOf("freelance", "client", "project", "फ्रीलांस"),
        "interest" to listOf("interest", "dividend", "ब्याज", "लाभांश"),
        "gift" to listOf("gift", "bonus", "तोहफा", "गिफ्ट", "बोनस"),
    )

    fun parse(
        rawTranscript: String,
        categories: List<Category>,
        accounts: List<AccountEntity>,
        defaultCurrency: String = Money.DEFAULT_CURRENCY,
        numberNormalizer: SpokenNumberNormalizer = LocalSpokenNumberNormalizer,
    ): ParsedVoiceDraft {
        val clipped = rawTranscript.trim().take(MAX_INPUT_CHARS)
        if (clipped.isEmpty()) {
            return ParsedVoiceDraft(TxType.EXPENSE, null, defaultCurrency, null, null, null, note = "", rawTranscript = "", confidence = 0f)
        }
        val normalized = numberNormalizer.normalize(clipped)
        val lower = normalized.lowercase()

        // 1. Extract amount (first valid positive monetary value).
        val amountMinor = AMOUNT_TOKEN.findAll(normalized)
            .mapNotNull { m -> Money.parse(m.groupValues[1], defaultCurrency) }
            .firstOrNull()

        // 2. Partition accounts.
        val openAccounts = accounts.filter { !it.isArchived }
        val people = openAccounts.filter { it.type == AccountType.PERSON_IOU }
        val nonPeople = openAccounts.filter { it.type != AccountType.PERSON_IOU }

        // 3. Detect split intent & extract named friends.
        val splitKeyword = SPLIT_KEYWORDS.firstOrNull { lower.contains(it) }
        val splitParticipants = mutableListOf<String>()
        val unresolvedNames = mutableListOf<String>()
        if (splitKeyword != null) {
            val afterSplit = normalized.substring(lower.indexOf(splitKeyword) + splitKeyword.length).trim()
            val candidateTokens = afterSplit.split(Regex("""[\s,&/]+"""))
                .map { it.trim(',', '.', ':') }
                .filter { it.isNotEmpty() && it.lowercase() !in STOP_WORDS && it.none(Char::isDigit) }
            for (token in candidateTokens) {
                val matched = matchPerson(token, people)
                if (matched != null) {
                    if (matched.id !in splitParticipants) splitParticipants += matched.id
                } else if (token.length >= 2) {
                    // Preserve original spoken capitalization for inline "+ Add <Name>" prompt.
                    if (token !in unresolvedNames) unresolvedNames += token
                }
            }
        }

        // 4. Detect TxType.
        val mentionedPerson = matchAnyPersonIn(lower, people)
        val txType = when {
            CARD_BILL_KEYWORDS.any { lower.contains(it) } -> TxType.CARD_BILL
            TRANSFER_KEYWORDS.any { lower.contains(it) } -> TxType.TRANSFER
            INCOME_KEYWORDS.any { lower.contains(it) } -> TxType.INCOME
            splitKeyword != null -> TxType.EXPENSE
            mentionedPerson != null && IOU_REPAID_KEYWORDS.any { lower.contains(it) } -> TxType.IOU_REPAID
            mentionedPerson != null && IOU_BORROWED_KEYWORDS.any { lower.contains(it) } -> TxType.IOU_BORROWED
            mentionedPerson != null && IOU_LENT_KEYWORDS.any { lower.contains(it) } -> TxType.IOU_LENT
            else -> TxType.EXPENSE
        }

        // 5. Match source / target accounts.
        val matchedAccount = matchNonPersonAccount(lower, nonPeople, preferCard = CARD_KEYWORDS.any { lower.contains(it) }, preferCash = CASH_KEYWORDS.any { lower.contains(it) })
        val cashFallback = openAccounts.firstOrNull { it.id == DefaultAccount.ID } ?: openAccounts.firstOrNull { it.type == AccountType.CASH }
        val bankFallback = openAccounts.firstOrNull { it.type == AccountType.BANK_UPI }
        val cardFallback = openAccounts.firstOrNull { it.type == AccountType.CREDIT_CARD }

        var accountId: String? = null
        var targetAccountId: String? = null
        when (txType) {
            TxType.EXPENSE -> {
                accountId = matchedAccount?.id ?: cashFallback?.id ?: bankFallback?.id
            }
            TxType.INCOME -> {
                accountId = matchedAccount?.takeIf { it.type in TxType.INCOME.accounts }?.id ?: bankFallback?.id ?: cashFallback?.id
            }
            TxType.CARD_BILL -> {
                targetAccountId = matchedAccount?.takeIf { it.type == AccountType.CREDIT_CARD }?.id ?: cardFallback?.id
                accountId = openAccounts.firstOrNull { it.type == AccountType.BANK_UPI && it.id != targetAccountId }?.id ?: cashFallback?.id
            }
            TxType.TRANSFER -> {
                val transferEligible = nonPeople.filter { it.type in TxType.TRANSFER.accounts }
                val mentionedInOrder = transferEligible.mapNotNull { acc ->
                    val pos = matchPosition(lower, acc.name)
                    pos?.let { acc to it }
                }.sortedBy { it.second }.map { it.first }
                accountId = mentionedInOrder.getOrNull(0)?.id ?: matchedAccount?.takeIf { it.type in TxType.TRANSFER.accounts }?.id ?: bankFallback?.id
                targetAccountId = mentionedInOrder.getOrNull(1)?.id
                    ?: if (CASH_KEYWORDS.any { lower.contains(it) } && accountId != cashFallback?.id) cashFallback?.id
                    else transferEligible.firstOrNull { it.id != accountId }?.id
            }
            TxType.IOU_LENT -> {
                accountId = matchedAccount?.takeIf { it.type in TxType.IOU_LENT.accounts }?.id ?: cashFallback?.id ?: bankFallback?.id
                targetAccountId = mentionedPerson?.id
            }
            TxType.IOU_REPAID, TxType.IOU_BORROWED -> {
                accountId = mentionedPerson?.id
                targetAccountId = matchedAccount?.takeIf { it.type in TxType.IOU_REPAID.targets }?.id ?: cashFallback?.id ?: bankFallback?.id
            }
            else -> {
                accountId = matchedAccount?.id ?: cashFallback?.id
            }
        }

        // 6. Match category respecting category kind.
        val desiredKind = if (txType == TxType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        val eligibleCats = categories.filter { !it.hidden && (it.kind == desiredKind || it.kind == CategoryKind.BOTH) }
            .ifEmpty { categories.filter { !it.hidden } }
        val categoryId = if (txType == TxType.EXPENSE || txType == TxType.INCOME) {
            matchCategory(lower, eligibleCats)?.id
        } else {
            null
        }

        // 7. Compute confidence score (`0..1`).
        var score = 0f
        if (amountMinor != null) score += 0.45f
        if (accountId != null) score += 0.2f
        if (categoryId != null || txType !in setOf(TxType.EXPENSE, TxType.INCOME)) score += 0.2f
        if (splitKeyword == null || splitParticipants.isNotEmpty() || unresolvedNames.isNotEmpty()) score += 0.15f

        return ParsedVoiceDraft(
            txType = txType,
            amountMinor = amountMinor,
            currency = defaultCurrency,
            categoryId = categoryId,
            accountId = accountId,
            targetAccountId = targetAccountId,
            splitParticipants = splitParticipants,
            splitWithMe = true,
            splitMode = if (splitKeyword != null) SplitMode.EQUAL else null,
            unresolvedNames = unresolvedNames,
            note = clipped,
            rawTranscript = clipped,
            confidence = score.coerceIn(0f, 1f),
        )
    }

    private fun matchPerson(token: String, people: List<AccountEntity>): AccountEntity? {
        val t = token.lowercase()
        return people.firstOrNull { it.name.equals(token, ignoreCase = true) }
            ?: people.firstOrNull { it.name.lowercase().startsWith(t) && t.length >= 2 }
    }

    private fun matchAnyPersonIn(lower: String, people: List<AccountEntity>): AccountEntity? =
        people.sortedByDescending { it.name.length }.firstOrNull { person ->
            val pName = person.name.lowercase()
            lower.contains(pName) || firstTokenMatches(lower, pName)
        }

    private fun matchNonPersonAccount(lower: String, accounts: List<AccountEntity>, preferCard: Boolean, preferCash: Boolean): AccountEntity? {
        // First: match explicit account name or primary brand token (e.g. "HDFC" + "card" -> "HDFC Card" over "HDFC Bank").
        val byName = accounts
            .filter { acc ->
                val full = acc.name.lowercase()
                full.isNotBlank() && (lower.contains(full) || firstTokenMatches(lower, full))
            }
            .sortedWith(
                compareByDescending<AccountEntity> {
                    (preferCard && it.type == AccountType.CREDIT_CARD) || (preferCash && it.type == AccountType.CASH)
                }.thenByDescending { lower.contains(it.name.lowercase()) }
                    .thenByDescending { it.name.length },
            )
            .firstOrNull()
        if (byName != null) return byName
        if (preferCash) return accounts.firstOrNull { it.id == DefaultAccount.ID } ?: accounts.firstOrNull { it.type == AccountType.CASH }
        if (preferCard) return accounts.firstOrNull { it.type == AccountType.CREDIT_CARD }
        return null
    }

    private fun matchPosition(lower: String, name: String): Int? {
        val full = name.lowercase()
        if (full.isNotBlank()) {
            val fullIdx = lower.indexOf(full)
            if (fullIdx >= 0) return fullIdx
        }
        val first = full.split(' ').firstOrNull()?.takeIf { it.length >= 3 } ?: return null
        return Regex("""(?<![\p{L}\d])${Regex.escape(first)}(?![\p{L}\d])""").find(lower)?.range?.first
    }

    private fun firstTokenMatches(lower: String, name: String): Boolean = matchPosition(lower, name) != null

    private fun matchCategory(lower: String, categories: List<Category>): Category? {
        // Direct category name match first.
        categories.firstOrNull { cat ->
            val label = (cat.name ?: cat.builtinKey).orEmpty().lowercase()
            label.length >= 3 && lower.contains(label)
        }?.let { return it }
        // Built-in bilingual hint dictionary.
        for ((key, hints) in CATEGORY_HINTS) {
            if (hints.any { lower.contains(it) }) {
                categories.firstOrNull { it.builtinKey == key }?.let { return it }
            }
        }
        return null
    }
}
