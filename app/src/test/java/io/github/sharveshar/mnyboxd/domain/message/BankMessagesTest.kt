// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.domain.message

import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * Messages in the wording Indian banks use. All of them are made up: no real person, account,
 * phone or reference number.
 */
class BankMessagesTest {
    private val today = LocalDate.parse("2026-12-24")
    private fun read(text: String) = BankMessages.read(text, today)

    /** A payment and everything it should say. */
    private fun pay(
        name: String, text: String, paise: Long?, place: String, digits: String?, bank: String?,
        type: TransactionType = TransactionType.EXPENSE, channel: PaymentChannel? = null, date: String? = "2026-12-24", time: String? = null, card: MessageCard? = null,
    ) {
        val m = read(text)
        assertEquals("$name: kind", MessageKind.PAYMENT, m.kind)
        assertEquals("$name: type", type, m.type)
        assertEquals("$name: amount", paise, m.amountPaise)
        assertEquals("$name: place", place, m.place)
        assertEquals("$name: digits", digits, m.digits.firstOrNull())
        assertEquals("$name: bank", bank, m.bank)
        assertEquals("$name: channel", channel, m.channel)
        assertEquals("$name: date", date?.let(LocalDate::parse), m.date)
        assertEquals("$name: time", time?.let(LocalTime::parse), m.time)
        assertEquals("$name: card", card, m.card)
    }

    private val upi = PaymentChannel.UPI
    private val income = TransactionType.INCOME

    @Test fun `HDFC Bank`() {
        pay("sent", "Sent Rs.500.00\nFrom HDFC Bank A/C *1234\nTo SWIGGY LIMITED\nOn 24/12/26\nRef 100000000001\nNot You?\nCall 18000000000/SMS BLOCK UPI to 7000000000", 500_00, "Swiggy", "1234", "hdfc", channel = upi)
        pay("sent, one line", "Amt Sent Rs.45.00 From HDFC Bank A/C *1234 To RAVI TEA STALL On 24-12 Ref 100000000002 Not You? Call 18000000000/SMS BLOCK UPI to 7000000000", 45_00, "Ravi Tea Stall", "1234", "hdfc", channel = upi)
        pay("mandate", "UPI Mandate: Sent Rs.649.00 from HDFC Bank A/c 1234 To NETFLIX 24/12/26 Ref 100000000020 Not You? Call 18000000000", 649_00, "Netflix", "1234", "hdfc", channel = upi)
        pay("card", "Spent Rs.1234.50 On HDFC Bank Card 5678 At AMAZON PAY INDIA PRIVA On 2026-12-23:14:32:10.Not You? To Block+Reissue Call 18000000000/SMS BLOCK CC 5678 to 7000000000", 1234_50, "Amazon Pay India", "5678", "hdfc", channel = PaymentChannel.CREDIT_CARD, date = "2026-12-23", time = "14:32", card = MessageCard.CREDIT)
        pay("card through UPI", "Txn Rs.240.00\nOn HDFC Bank Card 5678\nAt q123456789@ybl\nby UPI 100000000022\nOn 24-12\nNot You?\nCall 18000000000/SMS BLOCK CC 5678 to 7000000000", 240_00, "", "5678", "hdfc", channel = upi, card = MessageCard.CREDIT)
        pay("salary", "Update! INR 50,000.00 deposited in HDFC Bank A/c XX1234 on 01-DEC-26 for NEFT Cr-ABCD0000001-ACME TEXTILES PVT LTD-SALARY DEC-ABCDN12026120100000001.Avl bal INR 1,23,456.00. Cheque deposits in A/C are subject to clearing", 50_000_00, "Acme Textiles", "1234", "hdfc", income, PaymentChannel.BANK_TRANSFER, "2026-12-01")
        pay("received", "Credit Alert!\nRs.250.00 credited to HDFC Bank A/c XX1234 on 24-12-26 from VPA priya.s@okaxis (UPI 100000000003)", 250_00, "Priya S", "1234", "hdfc", income, upi)
        pay("auto debit", "UPDATE: INR 1,500.00 debited from HDFC Bank XX1234 on 24-DEC-26. Info: ACH D- TP ACH GROWW-9900. Avl bal:INR 12,345.00", 1500_00, "Groww", "1234", "hdfc")
        pay(
            "email", "Dear Customer, Greetings from HDFC Bank! Rs.120.00 is debited from your account ending 1234 towards VPA meenastores@ybl (MEENA STORES) on 24-12-26. " +
                "UPI transaction reference no.: 100000000021. If you did not authorise this, please report it by calling 18000000000. Never share your PIN or OTP with anyone.",
            120_00, "Meena Stores", "1234", "hdfc", channel = upi,
        )
    }

    @Test fun `State Bank of India`() {
        pay("sent", "Dear UPI user A/C X1234 debited by 500.0 on date 24Dec26 trf to SWIGGY Refno 100000000004. If not u? call 1800000000. -SBI", 500_00, "Swiggy", "1234", "sbi", channel = upi)
        pay("received", "Dear SBI User, your A/c X1234-credited by Rs.5000 on 24Dec26 transfer from RAHUL K Ref No 100000000005 -SBI", 5000_00, "Rahul K", "1234", "sbi", income)
        pay("IMPS", "Dear Customer, your a/c no. XXXXXXXX1234 is credited by Rs.50,000.00 on 01-12-26 by a/c linked to mobile 9XXXXXX999-MEENA (IMPS Ref no 100000000006). -SBI", 50_000_00, "Meena", "1234", "sbi", income, PaymentChannel.BANK_TRANSFER, "2026-12-01")
        pay("salary", "Your A/C XXXXX123456 has credit of Rs 50,000.00 on 01/12/26 BY SALARY. Avl Bal Rs 1,23,456.78.-SBI", 50_000_00, "Salary", "123456", "sbi", income, date = "2026-12-01")
        pay("card", "Rs.780.00 spent on your SBI Credit Card ending 4321 at DMART AVENUE SUPERMAR on 22/12/26. Trxn. not done by you? Report at https://example.com/x", 780_00, "Dmart Avenue Supermar", "4321", "sbi", channel = PaymentChannel.CREDIT_CARD, date = "2026-12-22", card = MessageCard.CREDIT)
        pay("debit card", "Dear Customer, transaction number 100001 for Rs.349.00 by SBI Debit Card X9876 done at BIG BAZAAR on 24Dec26 at 14:32:10. Your updated available balance is Rs.12345.67. If not done by you, forward this SMS to 7000000000", 349_00, "Big Bazaar", "9876", "sbi", channel = PaymentChannel.DEBIT_CARD, time = "14:32", card = MessageCard.DEBIT)
    }

    @Test fun `ICICI Bank`() {
        pay("sent", "ICICI Bank Acct XX123 debited for Rs 500.00 on 24-Dec-26; ZEPTO credited. UPI:100000000007. Call 18000000 for dispute. SMS BLOCK 123 to 7000000000.", 500_00, "Zepto", "123", "icici", channel = upi)
        pay("received", "Dear Customer, Acct XX123 is credited with Rs 5000.00 on 24-Dec-26 from RAHUL KUMAR. UPI:100000000008-ICICI Bank.", 5000_00, "Rahul Kumar", "123", "icici", income, upi)
        pay("card", "INR 500.00 spent using ICICI Bank Card XX4455 on 24-Dec-26 on SWIGGY. Avl Limit: INR 95,000.00. If not you, call 1800 0000/SMS BLOCK 4455 to 7000000000.", 500_00, "Swiggy", "4455", "icici", channel = PaymentChannel.CREDIT_CARD, card = MessageCard.CREDIT)
        pay("salary", "ICICI Bank Account XX123 credited:Rs. 50,000.00 on 01-Dec-26. Info NEFT-HDFCN12026120100000001-ACME TEXTILES. Available Balance is Rs. 1,23,456.00.", 50_000_00, "Acme Textiles", "123", "icici", income, PaymentChannel.BANK_TRANSFER, "2026-12-01")
    }

    @Test fun `Axis Bank`() {
        pay("sent", "INR 120.00 debited\nA/c no. XX1234\n24-12-26, 14:32:10\nUPI/P2M/100000000009/RAPIDO\nNot you? SMS BLOCKUPI Cust ID to 910000000000\nAxis Bank", 120_00, "Rapido", "1234", "axis", channel = upi, time = "14:32")
        pay("card", "Spent INR 999\nAxis Bank Card no. XX7788\n24-12-26 09:05:10 IST\nFLIPKART\nAvl Limit: INR 95000\nNot you? SMS BLOCK 7788 to 910000000000", 999_00, "Flipkart", "7788", "axis", channel = PaymentChannel.CREDIT_CARD, time = "09:05", card = MessageCard.CREDIT)
        // The sender's bank in the reference isn't the bank the message is from.
        pay("salary", "INR 50000.00 credited to A/c no. XX1234 on 01-12-26 at 10:11:12 IST. Info- NEFT/HDFC000001/ACME TEXTILES. Avl Bal- INR 123456.00 - Axis Bank", 50_000_00, "Acme Textiles", "1234", "axis", income, PaymentChannel.BANK_TRANSFER, "2026-12-01", "10:11")
    }

    @Test fun `other banks`() {
        pay("Kotak sent", "Sent Rs.500.00 from Kotak Bank AC X1234 to zomato-order@paytm on 24-12-26.UPI Ref 100000000010. Not you, https://example.com/Fraud", 500_00, "Zomato", "1234", "kotak", channel = upi)
        pay("Kotak received", "Received Rs.5000.00 in your Kotak Bank AC X1234 from rahul@okaxis on 24-12-26.UPI Ref:100000000011.", 5000_00, "Rahul", "1234", "kotak", income, upi)
        pay("PNB sent", "A/c X0298 debited INR 141.50 Dt 24-12-26 00:51:33 to GREEN MART thru UPI:100000000012.Bal INR 263.50 Not u? Fwd this SMS to 7000000000 to block UPI. -PNB", 141_50, "Green Mart", "0298", "pnb", channel = upi, time = "00:51")
        pay("PNB received", "A/c X0298 credited for INR 593.00 on 23-12-26 19:01:10 by ANITHA thru UPI.AvlBal INR 856.50 -PNB", 593_00, "Anitha", "0298", "pnb", income, upi, "2026-12-23", "19:01")
        pay("Canara sent", "Rs.60.00 paid thru A/C XX1234 on 24-12-26 14:32:10 to METRO RAIL, UPI Ref 100000000013. If not done, SMS BLOCKUPI to 7000000000.-Canara Bank", 60_00, "Metro Rail", "1234", "canara", channel = upi, time = "14:32")
        pay("Canara, no place", "An amount of INR 500.00 has been DEBITED to your account XXX123 on 24/12/2026. Total Avail.bal INR 12,345.00.Dial 1930 to report cyber fraud - Canara Bank", 500_00, "", "123", "canara")
        pay("Baroda sent", "Rs.500.00 Dr. from A/C XXXXXX1234 and Cr. to blinkit@icici. Ref:100000000014. AvlBal:Rs12345.67(2026:12:24 14:32:10). Not you? Call 1800000/5000-BOB", 500_00, "Blinkit", "1234", "bob", channel = upi, time = "14:32")
        pay("Baroda received", "Rs.5000 Credited to A/c ...1234 thru UPI/100000000015 by rahul_99. Total Bal:Rs.12345.67CR. Avlbl Amt:Rs.12345.67(24-12-2026 14:32:10) - Bank of Baroda", 5000_00, "Rahul", "1234", "bob", income, upi, time = "14:32")
        pay("Union", "A/c *1234 Debited for Rs:500.00 on 24-12-2026 14:32:10 by Mob Bk ref no 100000000016 Avl Bal Rs:12345.67.If not you, Call 1800000000 -Union Bank of India", 500_00, "", "1234", "union", time = "14:32")
        pay("IndusInd", "A/C *XX1234 debited by Rs 500.00 towards bigbasket@icici. RRN:100000000017. Avl Bal:12345.67. Not you? Call 18000000000 - IndusInd Bank", 500_00, "Bigbasket", "1234", "indusind", channel = upi, date = null)
        pay("IDFC First", "Your A/C XXXXXXX1234 is debited by INR 500.00 on 24/12/26 14:32. New Bal :INR 12,345.67. Not you? Call 18000000 - IDFC FIRST Bank", 500_00, "", "1234", "idfc", time = "14:32")
        pay("IDFC First card", "Transaction Successful! INR 500.00 spent on your IDFC FIRST Bank Credit Card ending XX1234 at UBER INDIA on 24 DEC 2026 at 02:32 PM Avbl Limit: INR 95000.00 If not done by you, call 180000000", 500_00, "Uber India", "1234", "idfc", channel = PaymentChannel.CREDIT_CARD, time = "14:32", card = MessageCard.CREDIT)
        pay("Federal", "Rs 75.00 debited via UPI on 24-12-2026 14:32:10 to VPA saravanabhavan@icici.Ref No 100000000018.Small txns?Use UPI Lite!-Federal Bank", 75_00, "Saravanabhavan", null, "federal", channel = upi, time = "14:32")
        pay("Yes Bank card", "INR 500.00 spent on YES BANK Card X1234 @DECATHLON 24-12-2026 02:32:10 pm. Avl Lmt INR 95,000.00. SMS BLKCC 1234 to 7000000000 if not you", 500_00, "Decathlon", "1234", "yes", channel = PaymentChannel.CREDIT_CARD, time = "14:32", card = MessageCard.CREDIT)
        pay("Amex", "Alert: You've spent INR 5,000.00 on your AMEX card ** 12345 at TAJ HOTELS on 24 December 2026 at 02:32 PM IST. Call 18000000000 if this was not made by you.", 5000_00, "Taj Hotels", "12345", "amex", time = "14:32", card = MessageCard.SOME)
        pay("Indian Bank", "Rs.200.00 debited from your A/c *1234 on 24-12-26 to VPA auto.raja@okhdfcbank. UPI:100000000019. Not you? SMS BLOCK to 7000000000 - Indian Bank", 200_00, "Auto Raja", "1234", "indian", channel = upi)
        pay("a bank nobody listed", "Your account XX1234 is debited for Rs 44,187 towards Ajio on Aug 13, 2026. RRN 100000000025.", 44_187_00, "Ajio", "1234", null, date = "2026-08-13")
    }

    @Test fun `wordings from emails and payment apps`() {
        pay("a UPI ID on its own", "Rs.7,361.93 debited from A/c XX1489 on 03-11-26. VPA netmeds@icici. UPI Ref: 100000000031", 7361_93, "Netmeds", "1489", null, channel = upi, date = "2026-11-03")
        pay("a dot inside a UPI ID", "Credit Alert! Rs.340.00 credited to Bank of Baroda A/c XX2429 on 10-06-26 from VPA anu.new@upi (UPI 100000000034)", 340_00, "Anu New", "2429", "bob", income, upi, "2026-06-10")
        pay("ICICI card email", "Dear Customer, Your ICICI Bank Credit Card XX4455 has been used for a transaction of INR 1,234.00 on Dec 23, 2026 at 02:32:10. Info: SWIGGY. The Available Credit Limit on your card is INR 95,000.00 and Total Credit Limit is INR 1,00,000.00.", 1234_00, "Swiggy", "4455", "icici", channel = PaymentChannel.CREDIT_CARD, date = "2026-12-23", time = "02:32", card = MessageCard.CREDIT)
        pay("Axis card email", "Dear Customer, Here's the summary of your transaction:\nTransaction Amount: INR 999\nMerchant Name: FLIPKART\nAxis Bank Credit Card No.: XX7788\nDate & Time: 24-12-2026, 09:05:10 IST\nAvailable Limit: INR 95000", 999_00, "Flipkart", "7788", "axis", channel = PaymentChannel.CREDIT_CARD, time = "09:05", card = MessageCard.CREDIT)
        pay("thanks for using", "Thank you for using your HDFC Bank Debit Card ending 9876 for Rs 1299.00 at CROMA RETAIL on 24-12-2026 18:22:01.", 1299_00, "Croma Retail", "9876", "hdfc", channel = PaymentChannel.DEBIT_CARD, time = "18:22", card = MessageCard.DEBIT)
        pay("loan EMI", "EMI of Rs 12,500.00 for loan a/c XX5521 has been debited from your HDFC Bank A/c XX1234 on 05-DEC-26.", 12_500_00, "Loan", "1234", "hdfc", date = "2026-12-05")
        pay("IMPS that went through", "IMPS of Rs.10,000.00 to SURESH from A/c XX1234 on 24-12-26 is successful. Ref 100000000040. - Kotak Bank", 10_000_00, "Suresh", "1234", "kotak", channel = PaymentChannel.BANK_TRANSFER)
        pay("autopay of a bill", "Your bill due amount of Rs.1,200.00 has been paid from A/c XX1234 to AIRTEL on 24-12-26. Avl Bal Rs.9,000", 1200_00, "Airtel", "1234", null)
        pay("from a payment app", "Paid ₹320 to Uber India Systems Pvt Ltd | UPI transaction ID 100000000038 | HDFC Bank 1234 | 24 Dec 2026, 02:15 PM", 320_00, "Uber India Systems", "1234", "hdfc", channel = upi, time = "14:15")
        pay("a long opening", "Dear Customer, This is to inform you that an amount of Rs. 500.00 has been debited from your account number XXXX1234 for a transaction to MEENA STORES. UPI Ref. no. 100000000051. -HDFC Bank", 500_00, "Meena Stores", "1234", "hdfc", channel = upi, date = null)
        pay("SBI without spaces", "Rs.500 debited@SBI UPI frm A/cX1234 on 24Dec26 RefNo 100000000057. If not done by u, fwd this SMS to 9000000000", 500_00, "", "1234", "sbi", channel = upi)
        pay("a card's yearly fee", "Dear Customer, Your A/c XX1234 is debited with INR 236.00 on 24-12-26 towards annual debit card charges. Avl bal INR 4,000 -Union Bank of India", 236_00, "Annual Debit Card Charges", "1234", "union")
        pay("salary in the info", "INR 45,000.00 credited to A/c XX1234 on 24-12-26. Info: SAL/ACME TEXTILES/DEC. -Axis Bank", 45_000_00, "Acme Textiles", "1234", "axis", income)
        pay("received in an app", "You've received ₹1,000.00 from Priya on PhonePe. Credited to your bank account XX1234.", 1000_00, "Priya", "1234", null, income, date = null)
        pay("toll", "FASTag: Rs.85.00 paid at PARANUR TOLL PLAZA for TN01AB1234 on 24-12-2026 14:32. Avl bal Rs.415", 85_00, "Paranur Toll Plaza", null, null, time = "14:32")
        pay("sent to you", "Rahul K sent you ₹500 on 24 Dec 2026", 500_00, "Rahul K", null, null, income)
    }

    @Test fun `money credited to someone else has left the account`() {
        pay("NEFT done", "HDFC Bank: NEFT money transfer Txn No N100000000041 for Rs.25,000.00 has been credited to LAKSHMI TRADERS on 24-12-2026 at 11:20:33", 25_000_00, "Lakshmi Traders", null, "hdfc", channel = PaymentChannel.BANK_TRANSFER, time = "11:20")
        pay("to the beneficiary", "NEFT of INR 25,000.00 to LAKSHMI TRADERS from A/c XX1234 credited to beneficiary on 24-12-26 at 11:20. -HDFC Bank", 25_000_00, "Lakshmi Traders", "1234", "hdfc", channel = PaymentChannel.BANK_TRANSFER, time = "11:20")
        assertEquals(income, read("Rs.500 credited to XX1234 on 24-12-26 from RAHUL").type)
        assertEquals(income, read("Rs.500 is credited to your account on 24-12-26").type)
    }

    @Test fun `a failed payment stays failed, even when it talks about money being debited`() {
        for (text in listOf(
            "Your UPI transaction of Rs.500.00 to SWIGGY has failed. Amount debited, if any, will be reversed in 3 working days. -SBI",
            "Dear Customer, txn of Rs.500 at SWIGGY failed but A/c XX1234 debited. It will be refunded by 28-12-26.",
        )) assertEquals(text, MessageKind.DECLINED, read(text).kind)
        val back = read("Your failed transaction of Rs.500.00 at SWIGGY has been credited back to your A/c XX1234 on 24-12-26. -SBI")
        assertEquals(MessageKind.PAYMENT, back.kind)
        assertEquals(income, back.type)
        assertTrue(back.refund)
    }

    @Test fun `what an income is about is noticed even when the payer doesn't say it`() {
        assertEquals("salary", read("INR 50,000.00 deposited in HDFC Bank A/c XX1234 on 01-DEC-26 for NEFT Cr-ABCD0000001-ACME TEXTILES-SALARY DEC").about)
        assertEquals("interest", read("Your a/c XX1234 is credited with INR 1,200.00 on 24-12-2026 towards interest").about)
        assertEquals("interest", read("Dividend of Rs.120.00 from TATA STEEL credited to A/c XX1234").about)
        assertEquals("", read("Rs.500 credited to your A/c XX1234 from RAHUL").about)
        assertEquals("", read("Rs.500 debited from A/c XX1234 towards interest").about)
    }

    @Test fun `cash paid in at a branch or a machine comes from Cash`() {
        for (text in listOf(
            "Dear Customer, INR 15,000.00 has been credited to your A/c XX1234 by cash deposit at CHENNAI ANNA NAGAR on 24-12-26. - Indian Bank",
            "Rs.15,000.00 cash deposited in your A/c XX1234 at CDM on 24-12-26. -SBI",
        )) {
            val m = read(text)
            assertEquals(text, MessageKind.PAYMENT, m.kind)
            assertEquals(text, TransactionType.TRANSFER, m.type)
            assertTrue(text, m.cashIn)
            assertTrue(text, !m.cashOut)
            assertEquals(text, 15_000_00L, m.amountPaise)
        }
        // A card's cashback isn't cash.
        assertEquals(income, read("Rs.50.00 cashback credited to your ICICI Bank Credit Card XX4455 on 24-Dec-26").type)
    }

    @Test fun `the bank is the one the money left, not the one it went to`() {
        assertEquals("kotak", read("Sent Rs.5000.00 From Kotak Mahindra Bank A/C X1234 To HDFC LIFE INSURANCE On 24-12-26 Ref 100000000023").bank)
        val sbi = read("Dear UPI user A/C X1234 debited by 5000.0 on date 24Dec26 trf to HDFC LIFE Refno 100000000024 -SBI")
        assertEquals("sbi", sbi.bank)
        assertEquals("HDFC Life", sbi.place)
        assertEquals("sbi", Banks.first("STATE BANK OF INDIA"))
        assertEquals("union", Banks.first("Union Bank of India"))
        assertEquals("boi", Banks.first("Bank of India"))
        assertEquals(setOf("southindian"), Banks.all("South Indian Bank"))
    }

    @Test fun `your own account comes before the other side's`() {
        assertEquals(listOf("1234", "9876"), read("Rs.500.00 transferred from A/c XX9876 to your A/c XX1234 on 24-12-26").digits)
        // A whole number is never kept, only its end.
        assertEquals("9012", read("Rs.500.00 debited from A/c 123456789012 on 24-12-26").digits.first())
    }

    @Test fun `cash from an ATM and a card bill paid are transfers`() {
        val atm = read("Dear Customer, Rs.2000 withdrawn from A/c XX1234 at SBI ATM S1AB000123 on 24Dec26. Available Balance Rs.10345.67. -SBI")
        assertEquals(TransactionType.TRANSFER, atm.type)
        assertTrue(atm.cashOut)
        assertEquals(2000_00L, atm.amountPaise)
        assertEquals("1234", atm.digits.first())

        for (text in listOf(
            "Dear SBI Customer, Rs.4000 withdrawn at SBI ATM S1AB000123 from A/cX1234 on 24Dec26 Transaction Number 100001. Available Balance Rs.10,000",
            "ATM WDL of Rs.4,000 on A/c XX1234 at CANARA ATM on 24-12-26. Avl Bal Rs. 5,000 -Canara Bank",
        )) {
            val m = read(text)
            assertEquals(text, MessageKind.PAYMENT, m.kind)
            assertTrue(text, m.cashOut)
            assertEquals(text, 4000_00L, m.amountPaise)
            assertEquals(text, "1234", m.digits.first())
        }
        // An ATM card's fee isn't cash.
        assertTrue(!read("Rs.177 debited from A/c XX1234 towards ATM card charges").cashOut)

        for (text in listOf(
            "Payment of Rs 5,000.00 has been received on your ICICI Bank Credit Card XX4455 through Bharat Bill Payment System on 24-DEC-26.",
            "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 5000.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 4455 ON 24-12-2026.YOUR AVAILABLE LIMIT IS RS. 95000.00",
        )) {
            val m = read(text)
            assertEquals(text, TransactionType.TRANSFER, m.type)
            assertTrue(text, m.cardPaid)
            assertEquals(text, 5000_00L, m.amountPaise)
            assertEquals(text, "4455", m.digits.first())
        }
    }

    @Test fun `a refund is income that says so`() {
        val shop = read("Refund of Rs.499.00 from MYNTRA credited to your ICICI Bank Credit Card XX4455 on 24-Dec-26.")
        assertEquals(MessageKind.PAYMENT, shop.kind)
        assertEquals(income, shop.type)
        assertTrue(shop.refund)
        assertEquals("Myntra", shop.place)
        val back = read("Dear Customer, Rs.500.00 reversed to your A/c XX1234 on 24-12-26 for failed UPI txn. -SBI")
        assertEquals(MessageKind.PAYMENT, back.kind)
        assertEquals(income, back.type)
        assertTrue(back.refund)
    }

    @Test fun `messages that aren't a payment say what they are`() {
        fun kind(k: MessageKind, text: String, paise: Long?) {
            val m = read(text)
            assertEquals(text, k, m.kind)
            assertEquals(text, paise, m.amountPaise)
        }
        kind(MessageKind.CODE, "123456 is SECRET OTP for txn of INR 500.00 at SWIGGY on HDFC Bank card ending 1234. OTP valid for 5 mins. Do not share OTP with anyone.", 500_00)
        kind(MessageKind.CODE, "OTP for Rs.500.00 at AMAZON is 654321. Valid for 10 mins. -SBI", 500_00)
        kind(MessageKind.CODE, "Use OTP 654321 to pay Rs.500.00 to AMAZON.", 500_00)
        kind(MessageKind.DECLINED, "Your transaction of Rs.500.00 at SWIGGY on HDFC Bank Card 5678 was declined due to insufficient limit.", 500_00)
        kind(MessageKind.DECLINED, "Dear Customer, UPI txn of Rs.500.00 from A/c XX1234 failed. If debited, amount will be reversed within 3 days. -SBI", 500_00)
        kind(MessageKind.NOT_YET, "Alert! INR 649.00 will be deducted on 28-12-26 from your HDFC Bank Card 5678 for NETFLIX mandate", 649_00)
        kind(MessageKind.NOT_YET, "RAHUL has requested money from you on Google Pay. On approving, INR 500.00 will be debited from your A/c - HDFC Bank", 500_00)
        kind(MessageKind.NOT_YET, "Your ICICI Bank Credit Card XX4455 statement is ready. Total due: INR 12,379.00. Min due: INR 1,559.00. Pay by 10-Jan-27.", null)
        kind(MessageKind.NOT_YET, "Payment of Rs.2,500.00 for your SBI Card ending 4321 is due on 05-01-27. Ignore if paid.", 2500_00)
        kind(MessageKind.NOT_YET, "Standing Instruction set for Rs.149.00 to SPOTIFY from HDFC Bank Card 5678.", 149_00)
        kind(MessageKind.UNKNOWN, "Dear customer, your A/c XX2892 balance is Rs. 3,48,381.00 as of today. -SBI", null)
        kind(MessageKind.UNKNOWN, "Lunch with Ravi tomorrow?", null)
        kind(MessageKind.UNKNOWN, "", null)
    }

    @Test fun `a payment that ends with a warning about OTPs is still a payment`() {
        val m = read("Rs.500.00 debited from A/c XX1234 on 24-12-26 to SWIGGY. Never share OTP with anyone. Avl bal is 12345. -SBI")
        assertEquals(MessageKind.PAYMENT, m.kind)
        assertEquals(500_00L, m.amountPaise)
    }

    @Test fun `balances and limits are never the amount, wherever they stand`() {
        assertEquals(500_00L, read("Avl Bal INR 12,345.00. INR 500.00 debited from A/c XX1234").amountPaise)
        assertEquals(500_00L, read("Available Limit is Rs.95,000. Rs.500 spent on your Credit Card XX1234 at SWIGGY").amountPaise)
        assertEquals(1_23_456_78L, read("INR 1,23,456.78 debited from A/c XX1234").amountPaise)
        assertEquals(500_00L, read("₹500 paid to SWIGGY from A/c XX1234").amountPaise)
        // More than MNYBOXD can hold: nothing rather than something wrong.
        assertNull(read("Rs.99999999999999 debited from A/c XX1234").amountPaise)
    }

    @Test fun `another currency is noticed, not misread`() {
        val m = read("USD 12.50 spent on ICICI Bank Card XX4455 on 24-Dec-26 at OPENAI. Avl Limit: INR 95,000.00")
        assertEquals(MessageKind.PAYMENT, m.kind)
        assertNull(m.amountPaise)
        assertTrue(m.foreign)
        assertEquals("Openai", m.place)
    }

    @Test fun `dates are never in the future, and a date without a year is the last one`() {
        assertNull(read("Rs.500 debited from A/c XX1234 on 28-12-26").date)
        assertEquals(LocalDate.parse("2025-12-28"), read("Rs.500 debited from A/c XX1234 On 28-12 Ref 100000000001").date)
        assertEquals(LocalDate.parse("2026-12-24"), read("Rs.500 debited from A/c XX1234 on 24 Dec 14:05").date)
        assertEquals(LocalTime.of(14, 5), read("Rs.500 debited from A/c XX1234 on 24 Dec 14:05").time)
        // Not a day that exists.
        assertNull(read("Rs.500 debited from A/c XX1234 on 31-11-26").date)
    }

    @Test fun `places are tidied for a note`() {
        fun place(raw: String) = read("Rs.500.00 debited from A/c XX1234 on 24-12-26 to $raw. UPI Ref 100000000001").place
        assertEquals("Marks AND Spencer".lowercase(), place("MARKS AND SPENCER").lowercase())
        assertEquals("KFC", place("KFC"))
        assertEquals("BSNL Recharge", place("BSNL RECHARGE"))
        assertEquals("Dominos Pizza", place("Dominos Pizza"))
        assertEquals("Netflix", place("netflixupi.payu@hdfcbank"))
        assertEquals("Rahul Kumar", place("rahul.kumar1990@okaxis"))
        // A phone number or a till's code says nothing.
        assertEquals("", place("9000000000@ybl"))
        assertEquals("", place("paytmqr2810050501011@paytm"))
        assertEquals("", place("BHARATPE.9000000001@fbpe"))
        assertEquals("Swiggy", place("swiggy@icici SWIGGY"))
        assertEquals("Rahul K", place("MR RAHUL K"))
        assertEquals("Dr Lal Pathlabs", place("DR LAL PATHLABS"))
        assertEquals("1MG", place("1MG"))
        assertEquals("Swiggy", place("SWIGGY. 24x7 help in the app"))
        assertEquals("S.K.Stores", place("S.K.STORES"))
    }

    @Test fun `hostile or huge text is read quickly and only in part`() {
        val started = System.nanoTime()
        for (text in listOf("a ".repeat(50_000), "to ".repeat(50_000), "Rs.1 debited to ".repeat(10_000), "x".repeat(100_000), "*".repeat(100_000), "OTP is ".repeat(20_000), "a/c no no no ".repeat(10_000), "1-1-1-".repeat(20_000))) read(text)
        assertTrue("took too long", System.nanoTime() - started < 5_000_000_000)
        // What comes after the part that is read doesn't count.
        assertNull(read(" ".repeat(1) + "z".repeat(BankMessages.MAX_LENGTH) + " Rs.500 debited").amountPaise)
        assertEquals(500_00L, read("Rs.500\u00A0debited\u200B from A/c XX1234\r\nto SWIGGY").amountPaise)
    }

    // --- Which account -------------------------------------------------------------------------

    private val salary = MessageAccount(1, "Salary", "HDFC Bank", AccountType.SAVINGS, listOf("1234"))
    private val regalia = MessageAccount(2, "Regalia", "HDFC Bank", AccountType.CREDIT_CARD, emptyList())
    private val sbi = MessageAccount(3, "SBI", "State Bank of India", AccountType.SAVINGS, emptyList())
    private val coral = MessageAccount(4, "ICICI Coral", "", AccountType.CREDIT_CARD, listOf("4455"))
    private val iciciPay = MessageAccount(5, "ICICI Pay", "", AccountType.CREDIT_CARD, emptyList())
    private val cash = MessageAccount(6, "Cash", "", AccountType.CASH, emptyList())
    private val all = listOf(salary, regalia, sbi, coral, iciciPay, cash)
    private fun account(text: String, accounts: List<MessageAccount> = all) = BankMessages.accountFor(read(text), accounts)

    @Test fun `the account is found by its last digits`() {
        assertEquals(1L, account("Rs.500 debited from HDFC Bank A/C *1234"))
        // Three digits, or six: the ends agree.
        assertEquals(1L, account("Rs.500 debited from HDFC Bank A/C XX234"))
        assertEquals(1L, account("Rs.500 debited from HDFC Bank A/C XXXX991234"))
        assertEquals(4L, account("INR 500.00 spent using ICICI Bank Card XX4455 on 24-Dec-26 on SWIGGY. Avl Limit: INR 95,000.00"))
        // The same digits at another bank are another account.
        assertEquals(3L, account("Rs.500 debited from A/C XX1234 -SBI"))
    }

    @Test fun `without digits it knows, by bank and kind when only one fits`() {
        assertEquals(2L, account("Spent Rs.500 On HDFC Bank Card 5678 At SWIGGY On 24-12-26. SMS BLOCK CC 5678"))
        assertEquals(3L, account("Dear UPI user A/C X9999 debited by 500.0 on date 24Dec26 trf to SWIGGY -SBI"))
        // Coral is known to end in 4455, so it can only be the other one.
        assertEquals(5L, account("INR 500.00 spent using ICICI Bank Card XX9999 on 24-Dec-26 on SWIGGY. Avl Limit: INR 95,000.00"))
        // A debit card without an account of its own is its bank account's.
        assertEquals(1L, account("Rs.349 spent by HDFC Bank Debit Card X9876 at BIG BAZAAR"))
        val card = MessageAccount(7, "HDFC debit card", "", AccountType.DEBIT_CARD, emptyList())
        assertEquals(7L, account("Rs.349 spent by HDFC Bank Debit Card X9876 at BIG BAZAAR", all + card))
    }

    @Test fun `when it can't tell, it doesn't guess`() {
        // The only HDFC account is known to end in something else.
        assertNull(account("Rs.500 debited from HDFC Bank A/C *9999"))
        assertNull(account("Rs.500 debited from Axis Bank A/C *9999"))
        assertNull(account("Rs.500 debited from A/C *9999"))
        val second = MessageAccount(8, "SBI Joint", "", AccountType.SAVINGS, emptyList())
        assertNull(account("Rs.500 debited from A/C *9999 -SBI", all + second))
        assertNull(account("Rs.500 debited from HDFC Bank A/C *1234", listOf(cash)))
        assertNull(account("Rs.500 debited", emptyList()))
    }

    @Test fun `the only account that isn't cash is it, unless it's at another bank`() {
        val main = MessageAccount(9, "Main", "", AccountType.SAVINGS, emptyList())
        assertEquals(9L, account("Rs.500 debited from HDFC Bank A/C *1234", listOf(main, cash)))
        assertNull(account("Rs.500 debited from HDFC Bank A/C *1234", listOf(sbi, cash)))
    }

    @Test fun `money between your own accounts is a transfer`() {
        val icici = MessageAccount(10, "ICICI", "", AccountType.SAVINGS, listOf("7777"))
        val paytm = MessageAccount(11, "Paytm", "", AccountType.WALLET, emptyList())
        val mine = all + icici + paytm
        fun route(text: String, accounts: List<MessageAccount> = mine) = BankMessages.route(read(text), accounts)

        assertEquals(MessageRoute(TransactionType.TRANSFER, 1, 10), route("Your HDFC Bank A/c XX1234 is debited for Rs.300.00 on 24-12-26 and credited to A/c XX7777"))
        assertEquals(MessageRoute(TransactionType.TRANSFER, 10, 1), route("Rs.300 credited to your HDFC Bank A/c XX1234 on 24-12-26 from A/c XX7777"))
        // A bill paid from the bank's side.
        assertEquals(MessageRoute(TransactionType.TRANSFER, 1, 4), route("Rs.5000 debited from HDFC Bank A/c XX1234 on 24-12-26 towards ICICI Bank Credit Card XX4455"))
        assertEquals(MessageRoute(TransactionType.TRANSFER, 1, 11), route("Rs 500 added to Paytm wallet from HDFC Bank A/c *1234"))
        // Cash, both ways, and a bill as the card's bank tells it: it doesn't say where the money came from.
        assertEquals(MessageRoute(TransactionType.TRANSFER, 1, 6), route("Rs.2000 withdrawn from HDFC Bank A/c XX1234 at ATM on 24-12-26"))
        assertEquals(MessageRoute(TransactionType.TRANSFER, 6, 1), route("Rs.2000 credited to your HDFC Bank A/c XX1234 by cash deposit on 24-12-26"))
        assertEquals(MessageRoute(TransactionType.TRANSFER, null, 4), route("Payment of Rs 5,000.00 has been received on your ICICI Bank Credit Card XX4455 on 24-DEC-26."))
        // Someone else's account, or two that could be meant.
        assertEquals(MessageRoute(TransactionType.EXPENSE, 1, null), route("Your HDFC Bank A/c XX1234 is debited for Rs.300.00 on 24-12-26 and credited to A/c XX9999"))
        assertEquals(MessageRoute(TransactionType.INCOME, null, 1), route("Rs.300 credited to your HDFC Bank A/c XX1234 on 24-12-26 from A/c XX9999"))
        assertEquals(MessageRoute(TransactionType.EXPENSE, 1, null), route("Rs 500 added to Paytm wallet from HDFC Bank A/c *1234", mine - paytm))
        assertEquals(MessageRoute(TransactionType.TRANSFER, 1, null), route("Rs.2000 withdrawn from HDFC Bank A/c XX1234 at ATM on 24-12-26", mine + MessageAccount(12, "Cash at home", "", AccountType.CASH, emptyList())))
    }

    @Test fun `last digits are kept short and compared by their ends`() {
        assertEquals("1234 5678", AccountDigits.clean(" 1234, 5678 "))
        assertEquals("9012", AccountDigits.clean("1234 5678 9012".replace(" ", "")))
        assertEquals("1234", AccountDigits.clean("XX1234 / 12"))
        assertEquals("1234", AccountDigits.clean("1234 1234"))
        // A whole number, however it's written, is cut to its last four.
        for (whole in listOf("4000 1234 5678 9010", "4000-1234-5678-9010", "4000123456789010", "501001 239010")) assertEquals(whole, "9010", AccountDigits.clean(whole))
        assertNull(AccountDigits.clean("none"))
        assertNull(AccountDigits.problem(""))
        assertNull(AccountDigits.problem("1234, 567"))
        assertEquals("Type at least 3 of the last digits", AccountDigits.problem("1234, 56"))
        assertEquals("Up to 4 numbers, with commas between them", AccountDigits.problem("111,222,333,444,555"))
        assertEquals("1234, 5678", AccountDigits.shown("1234 5678"))
        assertEquals("", AccountDigits.shown(null))
        assertEquals(listOf("1234", "5678"), AccountDigits.parse("1234 5678"))
        assertEquals(emptyList<String>(), AccountDigits.parse(null))
        assertTrue(AccountDigits.match("1234", "234"))
        assertTrue(AccountDigits.match("234", "991234"))
        assertTrue(!AccountDigits.match("1234", "123"))
        assertTrue(!AccountDigits.match("34", "1234"))
    }
}
