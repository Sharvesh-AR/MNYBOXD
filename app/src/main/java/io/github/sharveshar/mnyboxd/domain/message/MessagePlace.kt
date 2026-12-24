// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.message

/** Who was paid, or who paid: found by the words around the name, then tidied for a note. */
internal object MessagePlace {
    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private const val MONTH = "(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*"
    private const val NAME = """([^\n;(|]{2,60}?)"""
    /** Where a name ends: the next thing a message says. */
    private const val END = """(?=\s*(?:$|\n|[;(|]""" +
        """|,?\s+(?:on\s+(?:date\s+)?(?:\d|$MONTH\s+\d|your\s|(?:phonepe|google\s?pay|gpay|paytm|bhim|whatsapp|amazon\s?pay)(?![a-z])|[a-z]+\s+(?:first\s+)?(?:bank|card|credit|debit)(?![a-z]))|at\s+\d|by\s+(?:upi|rs|inr|mob)|for\s+(?:rs|inr|upi|neft|imps|₹|\d|[a-z]{2}\d)|and\s+(?:cr|dr)""" +
        """|ref|rrn|utr|upi|via\s|thru\s|through\s|using\s|dated\s|dt\s|avl|avbl|avail|bal|info|has\s|is\s|was\s|will\s|from\s|with\s|your\s|credited|debited|txn|trxn|imps|neft|rtgs|mandate""" +
        """|\d{1,2}[\-/]\d|\d{4}-\d|-\s*[a-z][a-z ]*$)""" +
        """|[.,](?![\w.\-]*@)\s*(?:$|\n|ref|upi|avl|avbl|avail|new|total|bal|rrn|utr|info|imps|neft|call|sms|not|if|on\s)""" +
        """|(?<=[a-z\d]{3})\.\s+[a-z\d]))"""

    /** A UPI ID with the name it belongs to: "VPA shop@ybl (SHOP)". */
    private val IN_BRACKETS = rx("""(?<![a-z])vpa\s+[^\s(]+@[^\s(]+\s*\(([^)\n]{2,60})\)""")

    /** Emails: "Merchant Name: SHOP" */
    private val MERCHANT = rx("""(?<![a-z])merchant(?:\s+name)?\s*:\s*$NAME$END""")

    private val PAID: List<Regex> = listOf(
        MERCHANT,
        // ICICI: "debited for Rs 500 on 24-Dec-26; SHOP credited"
        rx(""";\s*([^;\n]{2,60}?)\s+credited(?![a-z])"""),
        // Axis: "UPI/P2M/123456789012/SHOP"
        rx("""(?<![a-z])upi/(?:[a-z\d]{2,3}/)?\d{6,18}[/\-]([^/\n]{2,60}?)(?=/|\n|\.\s|$|\s+(?:avl|bal|not))"""),
        // ICICI cards: "on 24-Dec-26 on SHOP"
        rx("""(?<![a-z])on\s+\d{1,2}[\-/][a-z\d]{2,3}[\-/]\d{2,4}\s+(?:on|at)\s+$NAME$END"""),
        rx("""(?<![a-z])at\s+$NAME$END"""),
        rx("""(?<=\s)@\s*$NAME$END"""),
        rx("""(?<![a-z])(?:to|towards)\s+(?:vpa\s+|upi\s+id\s+)?$NAME$END"""),
        // Axis cards: the line after the date and time
        rx("""(?<=\n)\d{1,2}[\-/]\d{1,2}[\-/]\d{2,4}[,\s]{1,3}\d{1,2}:\d{2}(?::\d{2})?(?:\s*ist)?\s*\n\s*([a-z][^\n]{1,59})(?=\n|$)"""),
        rx("""(?<![a-z])vpa\s+$NAME$END"""),
        rx("""(?<![a-z])for\s+$NAME$END"""),
    )

    private val RECEIVED: List<Regex> = listOf(
        // HDFC: "for NEFT Cr-BANK0000001-EMPLOYER-SALARY"
        rx("""(?<![a-z])for\s+(?:neft|imps|rtgs)\s+cr-\w{1,20}-([^\-\n.]{2,60})"""),
        // SBI: "by a/c linked to mobile 9XXXXXX999-NAME (IMPS"
        rx("""(?<![a-z])linked\s+to\s+(?:mobile|vpa)\s+[^\s\-]{1,40}-$NAME$END"""),
        rx("""(?<![a-z])from\s+(?:vpa\s+)?$NAME$END"""),
        rx("""(?<![a-z])by\s+$NAME$END"""),
        rx("""(?:^|\n)$NAME\s+(?:has\s+)?(?:sent|paid)\s+you(?![a-z])"""),
    )

    /** "Info: ACH D- SHOP-1234", "Info NEFT-REF-EMPLOYER" */
    private val INFO = rx("""(?<![a-z])info\s*[:\-]?\s*([^\n]{2,90}?)(?=\.\s|\.?$|\n)""")

    /** Not a name, whatever it follows: "to your account", "by transfer", "to block". */
    private val NOT_A_NAME = setOf(
        "your", "you", "a/c", "ac", "acct", "account", "the", "this", "a", "an", "it", "us", "be", "any", "all", "pay", "block", "report", "dispute", "know", "view", "avoid",
        "bank", "card", "credit", "debit", "date", "mobile", "customer", "upi", "neft", "imps", "rtgs", "transfer", "cash", "cheque", "chq", "rs", "inr", "ref", "info",
        "avl", "avbl", "avail", "not", "txn", "transaction", "failed", "insufficient", "mob", "beneficiary", "payee", "using", "shopping", "help", "details", "more", "queries",
        "assistance", "inform", "ordering", "choosing", "being", "ensure", "enjoy", "check", "get", "keep", "make", "manage", "activate", "continue", "complete", "register", "contact", "visit", "call", "sms", "use", "least",
    )
    /** Words and amounts no name has: the match ran over a whole sentence. */
    private val SENTENCE = rx("""(?<![a-z])(?:you|your|that|has|have|been|is|are|was|will)(?![a-z])|(?:(?<![a-z])(?:rs|inr)[\s.:]{0,3}|₹\s?)\d""")
    private val NOISE = setOf("sal", "ach", "nach", "ecs", "tp", "c", "d", "cr", "dr", "neft", "imps", "rtgs", "upi", "bil", "inft", "onl", "mmt", "vin", "si", "pos", "inb", "p2m", "p2a")

    /** "1MG", "24SEVEN", "7-ELEVEN"; not "28Dec", "2nd" or "7000000000". */
    private val NUMBERED = rx("""^\d{1,3}-?(?!(?:st|nd|rd|th|am|pm|hrs?|mins?|days?|jan|feb|mar|apr|may|june?|july?|aug|sept?|oct|nov|dec)(?![a-z]))[a-z]{2,}(?![a-z\d])""")

    /** The name as the message has it ([raw], to be left out of the search for the bank) and as a note. */
    data class Found(val raw: String, val name: String)

    fun find(body: String, outgoing: Boolean): Found? {
        IN_BRACKETS.find(body)?.groupValues?.get(1)?.takeIf { firstWord(it) !in NOT_A_NAME && it.first().isLetter() }?.let { return Found(it, tidy(it)) }
        var nameless: Found? = null
        for (pattern in if (outgoing) PAID else RECEIVED) {
            var at = 0
            while (true) {
                val m = pattern.find(body, at) ?: break
                val raw = m.groupValues[1].trim()
                // "to 7000000000" is a number to call; "to 9000000000@ybl" is a payment.
                if (raw.isNotEmpty() && firstWord(raw) !in NOT_A_NAME && !SENTENCE.containsMatchIn(raw) && (raw.first().isLetter() || '@' in raw || NUMBERED.containsMatchIn(raw))) {
                    val found = Found(raw, tidy(raw))
                    if (found.name.isNotEmpty()) return found
                    nameless = nameless ?: found
                }
                // Look again from the next letter: a rejected match may have swallowed the right one.
                at = m.range.first + 1
            }
        }
        INFO.find(body)?.groupValues?.get(1)?.let { info ->
            val name = info.split('-', '/').firstNotNullOfOrNull { piece ->
                piece.split(' ').filter { w -> w.isNotBlank() && w.none(Char::isDigit) && w.lowercase() !in NOISE }.joinToString(" ").takeIf { it.any(Char::isLetter) }
            }
            if (name != null) return Found(info, tidy(name))
        }
        return nameless
    }

    private fun firstWord(s: String): String = s.lowercase().takeWhile { it.isLetter() || it == '/' }

    // --- Tidying -------------------------------------------------------------------------------

    /** Not SBI's "debited@SBI". */
    val UPI_ID = rx("""(?<![\w.\-])(?!(?:debited|credited)@)([\w.\-]{1,80})@([a-z][\w.]{0,40})""")
    private val COMPANY = rx("""[\s,.]+(?:pvt|priva?t?e?|limited|limite?|ltd|llp|inc)\.?$""")
    private val HONORIFIC = rx("""^(?:mr|mrs|ms|miss|shri|smt|m/s)\.?\s+""")
    /** "loan a/c XX5521" is a loan. */
    private val ACCOUNT_PART = rx("""(?:^|\s+)(?:a/c|acct?|account)(?![a-z]).*$""")
    private val ACRONYMS = setOf("SBI", "ICICI", "IDBI", "LIC", "IRCTC", "EMI", "SIP", "ATM", "UPI", "IOC", "ACT", "ECS")
    private val TITLES = setOf("DR", "ST", "MR", "MRS", "MS")
    /** Parts of a UPI ID that name the payment company or the till, not the shop. */
    private val HANDLE_NOISE = setOf(
        "upi", "pay", "payu", "paytm", "razorpay", "rzp", "billdesk", "billdeskpg", "cashfree", "cf", "pg", "qr", "bharatpe", "gpay", "phonepe", "vyapar",
        "order", "orders", "payment", "payments", "merchant", "ecom", "online", "ok", "mab",
    )

    fun tidy(raw: String): String {
        var s = raw.trim().trim('"', '\'', '*', '-', '.', ',', ':', '/', ' ')
        UPI_ID.find(s)?.let { id ->
            val rest = s.removeRange(id.range).trim(' ', '-', ',', '/')
            s = if (rest.any(Char::isLetter)) rest else fromHandle(id.groupValues[1])
        }
        // "rahul_99" is a UPI ID that lost its ending; "1MG" is a shop.
        if (' ' !in s && ('_' in s || s.count(Char::isDigit) >= 5)) s = fromHandle(s)
        s = s.replace(HONORIFIC, "").replace(ACCOUNT_PART, "")
        while (true) { val shorter = s.replace(COMPANY, ""); if (shorter == s) break; s = shorter }
        s = s.replace('_', ' ').replace(Regex("""\s+"""), " ").trim()
        if (s.count(Char::isLetter) < 2) return ""
        return titled(s).take(60).trim()
    }

    /** "zomato-order" → "zomato", "rahul.kumar1990" → "rahul kumar"; nothing for a phone number or a till's code. */
    private fun fromHandle(handle: String): String {
        val words = handle.lowercase().split('.', '-', '_').filter { p -> p.count(Char::isDigit) < 5 && !p.startsWith("paytmqr") }
            .map { it.trimEnd { c -> c.isDigit() } }
            .map { if (it.length > 6) it.removeSuffix("upi") else it }
            .filter { it.any(Char::isLetter) && it !in HANDLE_NOISE }
        return words.take(3).joinToString(" ").takeIf { it.length >= 3 }.orEmpty()
    }

    /** Shouted or whispered names get capitals: "GREEN MART" → "Green Mart", "KFC" stays. Mixed ones are left alone. */
    private fun titled(s: String): String {
        if (s != s.uppercase() && s != s.lowercase()) return s
        return s.split(' ').joinToString(" ") { w ->
            val up = w.uppercase()
            when {
                w.any(Char::isDigit) -> w
                up !in TITLES && (up in ACRONYMS || (up.length > 1 && up.all(Char::isLetter) && up.none { it in "AEIOUY" })) -> up
                else -> capitals(w)
            }
        }
    }

    /** A capital after anything that isn't a letter, so "S.K.STORES" is "S.K.Stores" and "HALDIRAM'S" is "Haldiram's". */
    private fun capitals(word: String): String = buildString {
        for (c in word) append(if (isEmpty() || !(last().isLetter() || last() == '\'')) c.uppercaseChar() else c.lowercaseChar())
    }
}
