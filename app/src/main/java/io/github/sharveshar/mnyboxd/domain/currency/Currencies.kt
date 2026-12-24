// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.currency

import io.github.sharveshar.mnyboxd.core.money.Money
import java.math.BigDecimal
import java.math.RoundingMode

/** A currency MNYBOXD knows: its ISO code, symbol and name. Amounts are kept in hundredths. */
data class Currency(val code: String, val symbol: String, val name: String)

/**
 * Other currencies, for trips and anything paid abroad. MNYBOXD is offline, so it never looks up
 * a rate: the user types what one unit cost in rupees (their card statement or exchange receipt),
 * and the rupee amount is what every total uses.
 */
object Currencies {
    val ALL = listOf(
        Currency("USD", "$", "US dollar"),
        Currency("EUR", "€", "Euro"),
        Currency("GBP", "£", "British pound"),
        Currency("AED", "AED", "UAE dirham"),
        Currency("SGD", "S$", "Singapore dollar"),
        Currency("THB", "฿", "Thai baht"),
        Currency("MYR", "RM", "Malaysian ringgit"),
        Currency("JPY", "¥", "Japanese yen"),
        Currency("AUD", "A$", "Australian dollar"),
        Currency("CAD", "C$", "Canadian dollar"),
        Currency("CHF", "CHF", "Swiss franc"),
        Currency("CNY", "CN¥", "Chinese yuan"),
        Currency("HKD", "HK$", "Hong Kong dollar"),
        Currency("NZD", "NZ$", "New Zealand dollar"),
        Currency("SAR", "SAR", "Saudi riyal"),
        Currency("QAR", "QAR", "Qatari riyal"),
        Currency("KWD", "KWD", "Kuwaiti dinar"),
        Currency("OMR", "OMR", "Omani rial"),
        Currency("BHD", "BHD", "Bahraini dinar"),
        Currency("LKR", "Rs", "Sri Lankan rupee"),
        Currency("NPR", "रू", "Nepalese rupee"),
        Currency("BDT", "৳", "Bangladeshi taka"),
        Currency("MVR", "Rf", "Maldivian rufiyaa"),
        Currency("IDR", "Rp", "Indonesian rupiah"),
        Currency("VND", "₫", "Vietnamese dong"),
        Currency("KRW", "₩", "South Korean won"),
        Currency("ZAR", "R", "South African rand"),
        Currency("TRY", "₺", "Turkish lira"),
        Currency("RUB", "₽", "Russian rouble"),
        Currency("SEK", "kr", "Swedish krona"),
    )

    fun find(code: String?): Currency? = ALL.firstOrNull { it.code == code }

    /** "$12.50", "€1,200" (Indian grouping is fine for every currency in a phone's own records). */
    fun format(code: String, hundredths: Long): String {
        val c = find(code)
        return (c?.symbol ?: code) + (if ((c?.symbol ?: code).length > 1) " " else "") + Money.format(hundredths, symbol = false)
    }

    /**
     * Rupees for [hundredths] of a currency at [rate] rupees per unit (exact, rounded half up to
     * the paisa). Null when the rate isn't a positive number or the result is out of range.
     */
    fun toPaise(hundredths: Long, rate: String): Long? {
        val r = parseRate(rate) ?: return null
        val paise = BigDecimal.valueOf(hundredths).multiply(r).setScale(0, RoundingMode.HALF_UP)
        return paise.takeIf { it.signum() > 0 && it <= BigDecimal.valueOf(Money.MAX_PAISE) }?.longValueExact()
    }

    /** "83.25" → 83.25: up to 6 decimals, more than zero, under a million. */
    fun parseRate(text: String): BigDecimal? {
        val t = text.trim()
        if (!Regex("""^\d{1,6}(\.\d{1,6})?$""").matches(t)) return null
        return BigDecimal(t).takeIf { it.signum() > 0 }
    }

    /** "USD=83.25;EUR=90.1" ↔ map, for the rates the user typed last. */
    fun parseRates(raw: String?): Map<String, String> = raw.orEmpty().split(';').mapNotNull { p ->
        val (k, v) = p.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
        if (find(k) != null && parseRate(v) != null) k to v else null
    }.toMap()

    fun serializeRates(rates: Map<String, String>): String = rates.entries.joinToString(";") { "${it.key}=${it.value}" }
}
