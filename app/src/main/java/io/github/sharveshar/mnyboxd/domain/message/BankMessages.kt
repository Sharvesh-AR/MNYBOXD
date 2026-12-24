// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.message

import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import java.time.LocalDate
import java.time.LocalTime

/** What a message says has happened. */
enum class MessageKind {
    /** Money moved. */
    PAYMENT,
    /** A one-time password: nothing is paid until it's used. */
    CODE,
    DECLINED,
    /** A request, a reminder, a statement, or a payment still to come. */
    NOT_YET,
    /** Nothing that reads like a payment. */
    UNKNOWN,
}

/** The card a message is about, as far as it says. */
enum class MessageCard { CREDIT, DEBIT, SOME }

/** What could be read from a bank's message. Everything is a suggestion for the user to check. */
data class BankMessage(
    val kind: MessageKind,
    /** Expense, income, or a transfer for cash taken out or paid in and a card bill paid. */
    val type: TransactionType,
    val amountPaise: Long?,
    /** The amount is in another currency, so [amountPaise] is null. */
    val foreign: Boolean,
    /** Who was paid, or who paid, tidied for a note; "" when the message doesn't say. */
    val place: String,
    /** The last digits of the accounts and cards mentioned, the user's own first. */
    val digits: List<String>,
    /** The bank it's from (a key of [Banks]). */
    val bank: String?,
    val card: MessageCard?,
    val channel: PaymentChannel?,
    val date: LocalDate?,
    val time: LocalTime?,
    /** Cash taken out, or paid in: a transfer to or from Cash. */
    val cashOut: Boolean,
    val cashIn: Boolean,
    val cardPaid: Boolean,
    val refund: Boolean,
    /** Income that says what it's for: "salary", "interest", or "". */
    val about: String,
)

/** An account as the message might name it. */
data class MessageAccount(val id: Long, val name: String, val institution: String, val type: AccountType, val digits: List<String>)

/** Where the money went from and to, among the user's accounts; null where the message doesn't say or more than one fits. */
data class MessageRoute(val type: TransactionType, val from: Long?, val to: Long?)

/**
 * Reads a bank's message the user shared (since 2.20): on the phone, with fixed rules, storing
 * nothing. Banks reword their messages every few months, so it looks for the parts they all have
 * (a verb, an amount, the account's last digits, a name) and not for whole templates.
 */
object BankMessages {
    /** More than any bank writes; the rest of a longer text isn't looked at. */
    const val MAX_LENGTH = 2_000

    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    /** "Not you? Call…" onwards is full of numbers and names that have nothing to do with the payment. */
    private val TAIL = rx(
        """(?<![a-z])(?:not\s+(?:you|u)(?![a-z])|if\s+(?:not|you|u|this|debited|already|paid)(?![a-z])|not\s+done\s+by|(?:trxn|txn)\.?\s+not\s+done|call\s+(?:us\s+)?(?:on\s+)?\+?\d|dial\s+\d|sms\s+(?:block|blk)""" +
            """|(?:fwd|forward)\s+this|to\s+block|small\s+txns|please\s+report|report\s+(?:at|it|to|this)|for\s+dispute|(?:never|do\s+not|don'?t)\s+share|https?://|www\.)""",
    )

    /** Money that has moved, in the two directions, and two verbs that depend on what follows. */
    private val DONE = rx(
        """(?<![a-z])(?:(debited|deducted|spent|sent|paid|withdrawn|charged|purchased|dr(?=\.?\s+from(?![a-z])))""" +
            """|(credited|received|deposited|refunded|reversed|credit(?=\s+(?:of|for)(?![a-z]))|cr(?=\.?\s+to(?![a-z])))|(transferred|added))(?![a-z])""",
    )
    /** "will be debited", "if debited", "not received": it hasn't. */
    private val HYPOTHETICAL = rx("""(?<![a-z])(?:will|would|shall|can|may|if|not|once|when|unless|until|already|to\s+be)(?:\s+(?:be|get|been|already|auto|automatically)){0,3}[\s\-]*$""")
    private val IF_ANY = rx("""^\s*,?\s*if\s+any(?![a-z])""")
    /** "credited to LAKSHMI TRADERS": someone else has it now. */
    private val TO_SOMEONE = rx("""^\s+(?:successfully\s+)?to\s+([^\n.]{2,60}?)(?=\s+(?:on|at|via|from|through|thru|for|by)\s|[.\n]|$)""")
    private val OWN_ACCOUNT = rx("""(?<![a-z])(?:your?|ur|a/?c|acct?|account|card|bank|wallet)(?![a-z])|[x*•.]\d{3}|^\d""")
    private val TO_YOU = rx("""^\s+(?:you|to\s+your?)(?![a-z])""")
    private val TO_YOURS = rx("""^[^\n]{0,60}?\sto\s+your(?![a-z])""")
    private val TO_A_WALLET = rx("""^\s+to\s+[^\n]{2,40}?\swallet\s+from(?![a-z])""")

    private val CODES = listOf(
        rx("""(?<![\d.,])\d{4,8}\s+is\s+(?:\w+\s+){0,4}?(?:otp|one[\s\-]*time|verification|code)(?![a-z])"""),
        rx("""(?<![a-z])(?:otp|one[\s\-]*time\s+(?:password|pin|code)|verification\s+code)(?![a-z])[\s\S]{0,160}?(?<![a-z])is\s*:?\s*\d{4,8}(?![\d,]|\.\d)"""),
        rx("""(?<![a-z])otp\s*:?\s*\d{4,8}(?!\d)"""),
    )
    private val DECLINED = rx("""(?<![a-z])(?:declined|failed|unsuccessful|not\s+successful|rejected|cancelled|could\s*(?:not|n'?t)\s+be|not\s+processed)(?![a-z])""")
    private val NOT_YET = rx("""(?<![a-z])(?:will\s+be|to\s+be\s+(?:debited|deducted|paid)|due|overdue|pending|request(?:ed|s)?|statement|scheduled|standing\s+instruction|mandate|upcoming|reminder|blocked|on\s+hold)(?![a-z])""")
    private val SOME_PAYMENT = rx("""(?<![a-z])(?:txn|trxn|transaction|purchase|payment|transfer|withdrawal|wdl|imps|neft|rtgs|thank\s+you\s+for\s+(?:using|shopping))(?![a-z])""")

    private const val NUMBER = """(\d{1,3}(?:,\d{2,3})+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)(?![\d,]*\d)"""
    private val RUPEES = rx("""(?:(?<![a-z])(?:rs|inr)(?![a-z])|₹)[\s.:]{0,4}$NUMBER""")
    /** SBI's "debited by 500.0" has no currency. */
    private val BARE = rx("""(?<![a-z])(?:debited|credited|deducted|withdrawn|spent|sent|paid)\s+(?:by|for|with|of)\s+$NUMBER(?!\s*[\-/]\d)""")
    private const val FILLER = """(?:[\s.:\-]|is|of|amt|amount|now|as|on|your|card|credit|total|rs|inr)*$"""
    private val BALANCE = rx("""(?:bal(?:ance)?|limit|lmt|avl[a-z]*|avbl[a-z]*|avail[a-z.]*|remaining)$FILLER""")
    private val DUE = rx("""(?:due|outstanding)$FILLER""")
    private val OTHER_CURRENCY = rx("""(?<![a-z])(?:us\$|usd|eur|gbp|aed|sgd|aud|cad|jpy|thb|myr|sar|qar|omr|kwd|bhd|lkr|npr|chf|hkd|cny|idr|vnd)(?![a-z])\s*\d|[$€£]\s*\d""")

    private val NAMED_DIGITS = rx("""(?<![a-z])(?:a/?cs?|acct?|account|card)(?![a-wyz])(?:[\s.:]|(?:no|number|ending|ends|with|in)(?![a-z])){0,12}[\sx*•.]{0,24}(\d{3,18})(?!\d)""")
    /** Payment apps: "HDFC Bank 1234" */
    private val BANK_DIGITS = rx("""(?<![a-z])bank\s(\d{3,6})(?!\d)""")
    private val MASKED_DIGITS = rx("""(?<![a-z\d])[x*•]{1,16}\s?(\d{3,6})(?!\d)""")
    private val YOURS = rx("""(?<![a-z])(?:your|ur)\s+(?:[\w&.]+\s+){0,4}$""")

    private val CREDIT_CARD = rx("""(?<![a-z])(?:credit\s+card|cc(?![a-z])|blkcc|cardmember|(?:avl|avbl|avail[a-z]*)\.?\s*(?:cr[a-z]*\s+)?(?:limit|lmt))""")
    private val DEBIT_CARD = rx("""(?<![a-z])(?:debit|atm)\s+card""")
    private val CARD_FEE = rx("""(?:debit|atm)\s+card\s+(?:annual|amc|maint[a-z]*|charges?|fees?|issu[a-z]*|renewal)""")
    private val A_CARD = rx("""(?<![a-z])card(?![a-z])""")
    private val CASH = rx("""(?<![a-z])(?:withdrawn|withdrawal|wdl|atm(?![\s\-]*(?:card|cum|charge|fee|usage)))(?![a-z])""")
    private val CASH_IN = rx("""(?<![a-z])cash\s+(?:has\s+been\s+|is\s+)?dep(?:osit(?:ed)?)?(?![a-z])""")
    private val A_PAYMENT = rx("""(?<![a-z])payment(?![a-z])""")
    private val REFUND = rx("""(?<![a-z])(?:refund|revers|cashback|credited\s+back)""")
    private val SALARY = rx("""(?<![a-z])(?:salary|payroll|wages)(?![a-z])""")
    private val INTEREST = rx("""(?<![a-z])(?:interest|dividend)(?![a-z])""")
    private val UPI = rx("""(?:(?<![a-z])|block)upi|(?<![a-z])vpa(?![a-z])""")
    private val BANK_TRANSFER = rx("""(?<![a-z])(?:neft|imps|rtgs)(?![a-z])""")
    private val NET_BANKING = rx("""(?<![a-z])net\s?banking(?![a-z])""")

    private val LINK = rx("""(?:https?://|www\.)\S+""")
    /** A reference like HDFCN12026…: it names the sender's bank. */
    private val REFERENCE = Regex("""\b(?=\w*\d{3})\w+\b""")

    fun read(text: String, today: LocalDate): BankMessage {
        val all = tidy(text)
        val body = TAIL.find(all)?.let { all.take(it.range.first) }?.takeIf(String::isNotBlank) ?: all
        val verb = DONE.findAll(body).firstOrNull {
            !HYPOTHETICAL.containsMatchIn(body.substring(maxOf(0, it.range.first - 40), it.range.first)) && !IF_ANY.containsMatchIn(body.substring(it.range.last + 1).take(20))
        }
        val incoming = verb != null && isIncoming(verb, body.substring(verb.range.last + 1).take(120))
        val amount = amount(body, paid = verb != null)
        val foreign = amount == null && OTHER_CURRENCY.containsMatchIn(body)
        val code = CODES.mapNotNull { it.find(all)?.range?.first }.minOrNull()
        val declined = DECLINED.find(body)?.range?.first
        val found = amount != null || foreign
        val kind = when {
            // "Rs.500 debited … never share your OTP" is a payment; "123456 is your OTP" comes before any verb.
            code != null && (verb == null || code < verb.range.first) -> MessageKind.CODE
            // "Txn failed but A/c debited": what comes back later is a message of its own.
            declined != null && (verb == null || !incoming && declined < verb.range.first) -> MessageKind.DECLINED
            verb != null && found -> MessageKind.PAYMENT
            NOT_YET.containsMatchIn(body) -> MessageKind.NOT_YET
            found && SOME_PAYMENT.containsMatchIn(body) -> MessageKind.PAYMENT
            else -> MessageKind.UNKNOWN
        }
        val withoutFees = body.replace(CARD_FEE, " ")
        val card = when {
            DEBIT_CARD.containsMatchIn(withoutFees) -> MessageCard.DEBIT
            CREDIT_CARD.containsMatchIn(all) -> MessageCard.CREDIT
            A_CARD.containsMatchIn(withoutFees) -> MessageCard.SOME
            else -> null
        }
        val refund = incoming && REFUND.containsMatchIn(body)
        val cashOut = !incoming && CASH.containsMatchIn(withoutFees)
        val cashIn = incoming && !refund && CASH_IN.containsMatchIn(body)
        val cardPaid = incoming && !refund && card != null && card != MessageCard.DEBIT && A_PAYMENT.containsMatchIn(body)
        val transfer = cashOut || cashIn || cardPaid
        val place = if (transfer) null else MessagePlace.find(body, outgoing = !incoming)
        val whenIt = MessageDate.find(body, today) ?: MessageDate.find(all, today)
        return BankMessage(
            kind = kind,
            type = if (transfer) TransactionType.TRANSFER else if (incoming) TransactionType.INCOME else TransactionType.EXPENSE,
            amountPaise = amount,
            foreign = foreign,
            place = place?.name.orEmpty(),
            digits = digits(body),
            bank = bank(all, place?.raw),
            card = card,
            channel = when {
                transfer -> null
                UPI.containsMatchIn(body) || MessagePlace.UPI_ID.containsMatchIn(body) -> PaymentChannel.UPI
                card == MessageCard.CREDIT -> PaymentChannel.CREDIT_CARD
                card == MessageCard.DEBIT -> PaymentChannel.DEBIT_CARD
                BANK_TRANSFER.containsMatchIn(body) -> PaymentChannel.BANK_TRANSFER
                NET_BANKING.containsMatchIn(body) -> PaymentChannel.NET_BANKING
                // "SMS BLOCK UPI to…" says what kind of payment it was.
                card == null && UPI.containsMatchIn(all) -> PaymentChannel.UPI
                else -> null
            },
            date = whenIt?.first,
            time = whenIt?.second,
            cashOut = cashOut,
            cashIn = cashIn,
            cardPaid = cardPaid,
            refund = refund,
            about = if (!incoming || transfer) "" else if (SALARY.containsMatchIn(body)) "salary" else if (INTEREST.containsMatchIn(body)) "interest" else "",
        )
    }

    /** One kind of space, no invisible characters, and no more than [MAX_LENGTH]. Lines are kept: some banks put one thing on each. */
    private fun tidy(text: String): String {
        val s = StringBuilder()
        for (c in text.take(MAX_LENGTH)) when {
            c == '\n' -> s.append('\n')
            c.isWhitespace() || c == '\u00A0' -> if (s.isNotEmpty() && s.last() != ' ') s.append(' ')
            c.isISOControl() || c.category == CharCategory.FORMAT -> Unit
            else -> s.append(c)
        }
        return s.lines().joinToString("\n") { it.trim() }.trim()
    }

    private fun isIncoming(verb: MatchResult, after: String): Boolean = when {
        verb.groupValues[2].isNotEmpty() -> TO_SOMEONE.find(after)?.let { OWN_ACCOUNT.containsMatchIn(it.groupValues[1]) } ?: true
        verb.groupValues[1].isNotEmpty() -> TO_YOU.containsMatchIn(after) && verb.value.lowercase() in setOf("sent", "paid")
        verb.value.equals("added", ignoreCase = true) -> !TO_A_WALLET.containsMatchIn(after)
        else -> TO_YOURS.containsMatchIn(after)
    }

    /** The first amount that isn't a balance, a limit or what's due; what was due counts once it's [paid]. */
    private fun amount(body: String, paid: Boolean): Long? {
        val amounts = RUPEES.findAll(body).map { it to body.substring(maxOf(0, it.range.first - 48), it.range.first) }.filter { (_, before) -> !BALANCE.containsMatchIn(before) }.toList()
        val rupees = amounts.firstOrNull { (_, before) -> !DUE.containsMatchIn(before) }?.first ?: BARE.find(body) ?: amounts.firstOrNull()?.first?.takeIf { paid }
        return rupees?.let { Money.parseRupees(it.groupValues[1]) }?.takeIf(Money::isValidAmount)
    }

    private fun digits(body: String): List<String> =
        (NAMED_DIGITS.findAll(body) + MASKED_DIGITS.findAll(body) + BANK_DIGITS.findAll(body))
            .sortedWith(compareBy({ !YOURS.containsMatchIn(body.substring(maxOf(0, it.range.first - 48), it.range.first)) }, { it.range.first }))
            .map { AccountDigits.shorten(it.groupValues[1]) }
            .distinct().take(4).toList()

    /** The first bank named, leaving out the payee, UPI IDs, links and references, which name other people's banks. */
    private fun bank(all: String, payee: String?): String? {
        var rest = if (payee.isNullOrEmpty()) all else all.replace(payee, " ", ignoreCase = true)
        for (other in listOf(LINK, MessagePlace.UPI_ID, REFERENCE)) rest = rest.replace(other, " ")
        return Banks.first(rest)
    }

    // --- Which accounts -------------------------------------------------------------------------

    /** [m] with the accounts filled in. Money that went from one of the user's own accounts to another is a transfer, whatever the message calls it. */
    fun route(m: BankMessage, accounts: List<MessageAccount>): MessageRoute {
        val own = accountFor(m, accounts)
        fun cash() = accounts.filter { it.type == AccountType.CASH }.singleOrNull()?.id
        /** The other account named, if its digits say it's one of the user's. */
        fun other(): Long? = m.digits.mapNotNull { d -> accounts.filter { a -> a.type != AccountType.CASH && a.id != own && a.digits.any { AccountDigits.match(it, d) } }.singleOrNull()?.id }.distinct().singleOrNull()
        /** "added to Paytm wallet" */
        fun wallet(): Long? = if (!m.place.contains("wallet", ignoreCase = true)) null else {
            val named = Banks.all(m.place)
            accounts.filter { it.type == AccountType.WALLET && it.id != own && Banks.all(it.name + " " + it.institution).any(named::contains) }.singleOrNull()?.id
        }
        return when {
            m.cashOut -> MessageRoute(TransactionType.TRANSFER, own, cash())
            m.cashIn -> MessageRoute(TransactionType.TRANSFER, cash(), own)
            m.cardPaid -> MessageRoute(TransactionType.TRANSFER, null, own)
            m.type == TransactionType.INCOME -> (if (own == null) null else other()).let { MessageRoute(if (it != null) TransactionType.TRANSFER else TransactionType.INCOME, it, own) }
            else -> (if (own == null) null else other() ?: wallet()).let { MessageRoute(if (it != null) TransactionType.TRANSFER else TransactionType.EXPENSE, own, it) }
        }
    }

    /** The account [m] is about, or null when more than one could be, or none. */
    fun accountFor(m: BankMessage, accounts: List<MessageAccount>): Long? {
        val usable = accounts.filter { it.type != AccountType.CASH }
        fun banksOf(a: MessageAccount) = Banks.all(a.name + " " + a.institution)
        /** Nothing about it says it's at another bank. */
        fun fits(a: MessageAccount) = m.bank == null || banksOf(a).let { it.isEmpty() || m.bank in it }
        for (d in m.digits) {
            usable.filter { a -> fits(a) && a.digits.any { AccountDigits.match(it, d) } }.singleOrNull()?.let { return it.id }
        }
        // An account whose digits are known, and are others, is another account. A debit card's own
        // number says nothing about its bank account, whose number is different anyway.
        fun other(a: MessageAccount) = m.digits.isNotEmpty() && a.digits.isNotEmpty() && !(m.card == MessageCard.DEBIT && a.type.isBank)
        val left = usable.filter { fits(it) && !other(it) }
        val kinds: List<(AccountType) -> Boolean> = when (m.card) {
            MessageCard.CREDIT -> listOf { it == AccountType.CREDIT_CARD }
            MessageCard.DEBIT -> listOf({ it == AccountType.DEBIT_CARD }, { it.isBank })
            MessageCard.SOME -> listOf({ it == AccountType.CREDIT_CARD }, { it == AccountType.DEBIT_CARD }, { it.isBank })
            null -> listOf({ it.isBank }, { it == AccountType.WALLET })
        }
        if (m.bank != null) {
            val atBank = left.filter { m.bank in banksOf(it) }
            for (kind in kinds) atBank.filter { kind(it.type) }.let { if (it.isNotEmpty()) return it.singleOrNull()?.id }
        }
        // Not even a bank to go by: only if there's nothing else it could be.
        return usable.singleOrNull()?.takeIf { it in left && kinds.any { kind -> kind(it.type) } }?.id
    }
}
