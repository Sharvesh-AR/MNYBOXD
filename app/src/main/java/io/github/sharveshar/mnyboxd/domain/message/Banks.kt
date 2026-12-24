// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.message

/** India's banks as their messages, and people's account names, spell them. */
internal object Banks {
    private val PATTERNS: Map<String, Regex> = linkedMapOf(
        "sbi" to """(?<![a-z])sbi|state bank""",
        "hdfc" to """(?<![a-z])hdfc""",
        "icici" to """(?<![a-z])icici""",
        "axis" to """(?<![a-z])axis(?![a-z])""",
        "kotak" to """(?<![a-z])kotak""",
        "pnb" to """(?<![a-z])pnb(?![a-z])|punjab national""",
        "bob" to """(?<![a-z])bob(?![a-z])|(?<![a-z])baroda(?![a-z])""",
        "canara" to """(?<![a-z])canara""",
        "union" to """(?<![a-z])union bank""",
        "indian" to """(?<!south )(?<![a-z])indian bank""",
        "iob" to """(?<![a-z])iob(?![a-z])|indian overseas""",
        "boi" to """(?<![a-z])boi(?![a-z])|(?<!state |union |central |reserve )(?<![a-z])bank of india""",
        "central" to """(?<![a-z])central bank""",
        "uco" to """(?<![a-z])uco(?![a-z])""",
        "maharashtra" to """bank of maharashtra|(?<![a-z])mahabank""",
        "idbi" to """(?<![a-z])idbi""",
        "idfc" to """(?<![a-z])idfc""",
        "yes" to """(?<![a-z])yes ?bank""",
        "indusind" to """(?<![a-z])indusind""",
        "federal" to """(?<![a-z])federal(?![a-z])""",
        "au" to """(?<![a-z])au ?(?:bank|small)""",
        "rbl" to """(?<![a-z])rbl""",
        "southindian" to """south indian bank|(?<![a-z])sib(?![a-z])""",
        "karnataka" to """karnataka bank""",
        "kvb" to """(?<![a-z])kvb(?![a-z])|karur vysya""",
        "cub" to """(?<![a-z])cub(?![a-z])|city union""",
        "tmb" to """(?<![a-z])tmb(?![a-z])|tamilnad mercantile""",
        "csb" to """(?<![a-z])csb(?![a-z])""",
        "dcb" to """(?<![a-z])dcb(?![a-z])""",
        "dbs" to """(?<![a-z])dbs(?![a-z])""",
        "bandhan" to """(?<![a-z])bandhan""",
        "equitas" to """(?<![a-z])equitas""",
        "ujjivan" to """(?<![a-z])ujjivan""",
        "amex" to """(?<![a-z])amex(?![a-z])|american express""",
        "hsbc" to """(?<![a-z])hsbc""",
        "citi" to """(?<![a-z])citi(?:bank)?(?![a-z])""",
        "sc" to """standard chartered|(?<![a-z])stanchart""",
        "paytm" to """(?<![a-z])paytm""",
        "airtel" to """airtel payments""",
        "ippb" to """(?<![a-z])ippb(?![a-z])|india post""",
        "onecard" to """(?<![a-z])one ?card(?![a-z])""",
    ).mapValues { Regex(it.value, RegexOption.IGNORE_CASE) }

    /** The bank named first in [text], or null. */
    fun first(text: String): String? =
        PATTERNS.mapNotNull { (key, words) -> words.find(text)?.let { key to it.range.first } }.minByOrNull { it.second }?.first

    /** Every bank named in [text]: an account's name and institution, say. */
    fun all(text: String): Set<String> = PATTERNS.filterValues { it.containsMatchIn(text) }.keys
}
