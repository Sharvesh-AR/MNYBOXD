// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import kotlin.time.Duration.Companion.minutes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Validates the exported Room schema (app/schemas) against the entities, and every migration
 * path from version 1 to [MnyboxdDatabase.VERSION]. When a new version is added, its schema is
 * exported automatically and this test must be extended with the new migration.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MigrationTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), MnyboxdDatabase::class.java)

    @Test fun `version 1 schema matches entities`() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL("INSERT INTO accounts (name, institution, type, opening_balance_paise, color_index, is_archived, sort_order, created_at) VALUES ('Cash', '', 'CASH', 0, 0, 0, 0, 0)")
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, MnyboxdDatabase.VERSION, true, *MnyboxdDatabase.MIGRATIONS)
        db.query("SELECT COUNT(*) FROM accounts").use {
            it.moveToFirst()
            assertEquals(1, it.getInt(0))
        }
        db.close()
    }

    @Test fun `migration to 2 adds month budgets and keeps everything else`() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL("INSERT INTO categories (id, `key`, name, kind, icon_key, color_index, is_archived, sort_order) VALUES (1, 'food', 'Food', 'EXPENSE', 'restaurant', 0, 0, 0)")
            execSQL("INSERT INTO budgets (category_id, amount_paise, updated_at) VALUES (NULL, 2000000, 0)")
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 2, true, *MnyboxdDatabase.MIGRATIONS)
        db.execSQL("INSERT INTO budget_overrides (month, category_id, amount_paise, updated_at) VALUES ('2026-12', 1, 900000, 0)")
        db.query("SELECT COUNT(*) FROM budgets").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
        db.query("SELECT amount_paise FROM budget_overrides WHERE month = '2026-12'").use { it.moveToFirst(); assertEquals(900000, it.getInt(0)) }
        db.close()
    }

    @Test fun `migration to 3 keeps every budget monthly and allows daily and weekly ones`() {
        helper.createDatabase(TEST_DB, 2).apply {
            execSQL("INSERT INTO categories (id, `key`, name, kind, icon_key, color_index, is_archived, sort_order) VALUES (1, 'food', 'Food', 'EXPENSE', 'restaurant', 0, 0, 0)")
            execSQL("INSERT INTO budgets (category_id, amount_paise, updated_at) VALUES (NULL, 2000000, 0)")
            execSQL("INSERT INTO budgets (category_id, amount_paise, updated_at) VALUES (1, 900000, 0)")
            execSQL("INSERT INTO budget_overrides (month, category_id, amount_paise, updated_at) VALUES ('2026-12', 1, 1200000, 0)")
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 3, true, *MnyboxdDatabase.MIGRATIONS)
        db.query("SELECT period FROM budgets ORDER BY id").use {
            val periods = buildList { while (it.moveToNext()) add(it.getString(0)) }
            assertEquals(listOf("MONTHLY", "MONTHLY"), periods)
        }
        db.query("SELECT COUNT(*) FROM budget_overrides").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
        db.execSQL("UPDATE budgets SET period = 'DAILY' WHERE category_id = 1")
        db.query("SELECT period FROM budgets WHERE category_id = 1").use { it.moveToFirst(); assertEquals("DAILY", it.getString(0)) }
        db.close()
    }

    @Test fun `migration to 4 adds savings goals and keeps everything else`() {
        helper.createDatabase(TEST_DB, 3).apply {
            execSQL("INSERT INTO accounts (id, name, institution, type, opening_balance_paise, color_index, is_archived, sort_order, created_at) VALUES (1, 'Cash', '', 'CASH', 100000, 0, 0, 0, 0)")
            execSQL("INSERT INTO categories (id, `key`, name, kind, icon_key, color_index, is_archived, sort_order) VALUES (1, 'food', 'Food', 'EXPENSE', 'restaurant', 0, 0, 0)")
            execSQL("INSERT INTO transactions (type, amount_paise, account_id, category_id, description, occurred_at, created_at, updated_at, client_ref) VALUES ('EXPENSE', 25000, 1, 1, 'Lunch', 0, 0, 0, 'r1')")
            execSQL("INSERT INTO budgets (category_id, amount_paise, updated_at, period) VALUES (NULL, 2000000, 0, 'WEEKLY')")
            execSQL("INSERT INTO budget_overrides (month, category_id, amount_paise, updated_at) VALUES ('2026-12', 1, 1200000, 0)")
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 4, true, *MnyboxdDatabase.MIGRATIONS)
        db.query("SELECT COUNT(*), SUM(amount_paise) FROM transactions").use { it.moveToFirst(); assertEquals(1, it.getInt(0)); assertEquals(25000, it.getInt(1)) }
        db.query("SELECT period FROM budgets").use { it.moveToFirst(); assertEquals("WEEKLY", it.getString(0)) }
        db.query("SELECT COUNT(*) FROM budget_overrides").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
        db.query("SELECT opening_balance_paise FROM accounts").use { it.moveToFirst(); assertEquals(100000, it.getInt(0)) }
        db.query("SELECT COUNT(*) FROM savings_goals").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
        db.execSQL("INSERT INTO savings_goals (id, name, target_paise, description, icon_key, target_date, status, is_archived, sort_order, created_at, updated_at) VALUES (1, 'Bike', 15000000, '', 'bike', '2027-12-31', 'ACTIVE', 0, 1, 0, 0)")
        db.execSQL("INSERT INTO goal_contributions (goal_id, kind, amount_paise, note, occurred_at, created_at) VALUES (1, 'DEPOSIT', 500000, '', 0, 0)")
        db.query("SELECT SUM(amount_paise) FROM goal_contributions WHERE goal_id = 1").use { it.moveToFirst(); assertEquals(500000, it.getInt(0)) }
        db.close()
    }

    @Test fun `migration to 5 adds subscriptions and keeps everything else`() {
        helper.createDatabase(TEST_DB, 4).apply {
            execSQL("INSERT INTO accounts (id, name, institution, type, opening_balance_paise, color_index, is_archived, sort_order, created_at) VALUES (1, 'Cash', '', 'CASH', 100000, 0, 0, 0, 0)")
            execSQL("INSERT INTO categories (id, `key`, name, kind, icon_key, color_index, is_archived, sort_order) VALUES (1, 'bills', 'Bills', 'EXPENSE', 'bills', 0, 0, 0)")
            execSQL("INSERT INTO transactions (type, amount_paise, account_id, category_id, description, occurred_at, created_at, updated_at, client_ref) VALUES ('EXPENSE', 64900, 1, 1, 'Netflix', 0, 0, 0, 'r1')")
            execSQL("INSERT INTO savings_goals (id, name, target_paise, description, icon_key, target_date, status, is_archived, sort_order, created_at, updated_at) VALUES (1, 'Bike', 15000000, '', 'bike', NULL, 'ACTIVE', 0, 1, 0, 0)")
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 5, true, *MnyboxdDatabase.MIGRATIONS)
        db.query("SELECT COUNT(*), SUM(amount_paise) FROM transactions").use { it.moveToFirst(); assertEquals(1, it.getInt(0)); assertEquals(64900, it.getInt(1)) }
        db.query("SELECT COUNT(*) FROM savings_goals").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
        db.query("SELECT COUNT(*) FROM subscriptions").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
        db.execSQL(
            "INSERT INTO subscriptions (id, name, amount_paise, frequency, next_due, billing_day, category_id, account_id, description, remind_days_before, reminded_for, status, created_at, updated_at) " +
                "VALUES (1, 'Netflix', 64900, 'MONTHLY', '2026-12-03', 3, 1, 1, '', 1, NULL, 'ACTIVE', 0, 0)",
        )
        db.execSQL("INSERT INTO subscription_payments (subscription_id, due_date, amount_paise, paid_on, created_at) VALUES (1, '2026-11-03', 64900, '2026-11-03', 0)")
        // Payments go with their subscription.
        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("DELETE FROM subscriptions")
        db.query("SELECT COUNT(*) FROM subscription_payments").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
        db.close()
    }

    @Test fun `migration to 6 adds lent and borrowed money and keeps everything else`() {
        helper.createDatabase(TEST_DB, 5).apply {
            execSQL("INSERT INTO accounts (id, name, institution, type, opening_balance_paise, color_index, is_archived, sort_order, created_at) VALUES (1, 'Cash', '', 'CASH', 100000, 0, 0, 0, 0)")
            execSQL("INSERT INTO transactions (type, amount_paise, account_id, description, occurred_at, created_at, updated_at, client_ref) VALUES ('INCOME', 50000, 1, 'Gift', 0, 0, 0, 'r1')")
            execSQL(
                "INSERT INTO subscriptions (id, name, amount_paise, frequency, next_due, billing_day, category_id, account_id, description, remind_days_before, reminded_for, status, created_at, updated_at) " +
                    "VALUES (1, 'Netflix', 64900, 'MONTHLY', '2026-12-03', 3, NULL, NULL, '', NULL, NULL, 'ACTIVE', 0, 0)",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 6, true, *MnyboxdDatabase.MIGRATIONS)
        db.query("SELECT COUNT(*), SUM(amount_paise) FROM transactions").use { it.moveToFirst(); assertEquals(1, it.getInt(0)); assertEquals(50000, it.getInt(1)) }
        db.query("SELECT COUNT(*) FROM subscriptions").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
        db.query("SELECT COUNT(*) FROM loans").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
        db.execSQL("INSERT INTO loans (id, kind, person, amount_paise, date, due_date, description, account_id, created_at, updated_at) VALUES (1, 'LENT', 'Rahul', 1000000, '2026-11-01', NULL, '', NULL, 0, 0)")
        db.execSQL("INSERT INTO loan_repayments (loan_id, amount_paise, date, note, account_id, created_at) VALUES (1, 200000, '2026-11-10', '', NULL, 0)")
        db.execSQL("INSERT INTO loan_ledger (id, account_id) VALUES (1, 1)")
        db.query("SELECT SUM(amount_paise) FROM loan_repayments WHERE loan_id = 1").use { it.moveToFirst(); assertEquals(200000, it.getInt(0)) }
        db.close()
    }

    @Test fun `migration to 7 adds credit card bill details and keeps every account as it was`() {
        helper.createDatabase(TEST_DB, 6).apply {
            execSQL("INSERT INTO accounts (id, name, institution, type, opening_balance_paise, credit_limit_paise, color_index, is_archived, sort_order, created_at) VALUES (1, 'HDFC', '', 'CREDIT_CARD', -500000, 10000000, 0, 0, 0, 0)")
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 7, true, *MnyboxdDatabase.MIGRATIONS)
        db.query("SELECT opening_balance_paise, credit_limit_paise, statement_day, due_day, bill_reminders, bill_paid, limit_alerted FROM accounts WHERE id = 1").use {
            it.moveToFirst()
            assertEquals(-500000, it.getInt(0))
            assertEquals(10000000, it.getInt(1))
            assertEquals(true, it.isNull(2))
            assertEquals(true, it.isNull(3))
            assertEquals(1, it.getInt(4))
            assertEquals(0, it.getInt(5))
            assertEquals(0, it.getInt(6))
        }
        db.execSQL("UPDATE accounts SET statement_day = 20, due_day = 8 WHERE id = 1")
        db.close()
    }

    @Test fun `migration to 8 adds repeating transactions, trips, receipts and splits and keeps every record`() {
        helper.createDatabase(TEST_DB, 7).apply {
            execSQL("INSERT INTO accounts (id, name, institution, type, opening_balance_paise, color_index, is_archived, sort_order, created_at) VALUES (1, 'Cash', '', 'CASH', 100000, 0, 0, 0, 0)")
            execSQL("INSERT INTO transactions (id, type, amount_paise, account_id, description, occurred_at, created_at, updated_at, client_ref) VALUES (1, 'EXPENSE', 50000, 1, 'Dinner', 0, 0, 0, 'r1')")
            execSQL("INSERT INTO loans (id, kind, person, amount_paise, date, due_date, description, account_id, created_at, updated_at) VALUES (1, 'LENT', 'Asha', 20000, '2026-11-01', NULL, '', NULL, 0, 0)")
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 8, true, *MnyboxdDatabase.MIGRATIONS)
        db.query("SELECT amount_paise, trip_id, foreign_currency, foreign_amount FROM transactions WHERE id = 1").use {
            it.moveToFirst()
            assertEquals(50000, it.getInt(0))
            assertEquals(true, it.isNull(1) && it.isNull(2) && it.isNull(3))
        }
        db.query("SELECT amount_paise, split_of FROM loans WHERE id = 1").use { it.moveToFirst(); assertEquals(20000, it.getInt(0)); assertEquals(true, it.isNull(1)) }
        db.execSQL("INSERT INTO trips (id, name, currency, start_date, end_date, budget_paise, is_archived, created_at, updated_at) VALUES (1, 'Goa', NULL, '2026-12-20', NULL, NULL, 0, 0, 0)")
        db.execSQL("UPDATE transactions SET trip_id = 1, foreign_currency = 'USD', foreign_amount = 600 WHERE id = 1")
        db.execSQL("INSERT INTO attachments (transaction_id, file_name, size_bytes, created_at) VALUES (1, 'a.jpg', 100, 0)")
        db.execSQL(
            "INSERT INTO recurring (type, amount_paise, account_id, description, every, repeat_interval, anchor_day, next_date, auto_add, status, created_at, updated_at) " +
                "VALUES ('INCOME', 5000000, 1, 'Salary', 'MONTHLY', 1, 1, '2027-01-01', 1, 'ACTIVE', 0, 0)",
        )
        db.query("SELECT COUNT(*) FROM recurring").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
        db.close()
    }

    @Test fun `migration to 9 adds favourites and keeps every record`() {
        helper.createDatabase(TEST_DB, 8).apply {
            execSQL("INSERT INTO accounts (id, name, institution, type, opening_balance_paise, color_index, is_archived, sort_order, created_at) VALUES (1, 'Cash', '', 'CASH', 100000, 0, 0, 0, 0)")
            execSQL("INSERT INTO transactions (id, type, amount_paise, account_id, description, occurred_at, created_at, updated_at, client_ref) VALUES (1, 'EXPENSE', 1500, 1, 'Tea', 0, 0, 0, 'r1')")
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 9, true, *MnyboxdDatabase.MIGRATIONS)
        db.query("SELECT COUNT(*), SUM(amount_paise) FROM transactions").use { it.moveToFirst(); assertEquals(1, it.getInt(0)); assertEquals(1500, it.getInt(1)) }
        db.execSQL("INSERT INTO favourites (name, type, amount_paise, account_id, category_id, channel, provider, sort_order, created_at, updated_at) VALUES ('Tea', 'EXPENSE', 1500, 1, 1, NULL, NULL, 0, 0, 0)")
        db.query("SELECT COUNT(*) FROM favourites").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
        db.close()
    }

    @Test fun `migration to 10 adds the last digits and keeps every account as it was`() {
        helper.createDatabase(TEST_DB, 9).apply {
            execSQL("INSERT INTO accounts (id, name, institution, type, opening_balance_paise, color_index, is_archived, sort_order, created_at) VALUES (1, 'Salary', 'HDFC Bank', 'SAVINGS', 100000, 3, 0, 0, 7)")
            execSQL("INSERT INTO accounts (id, name, institution, type, opening_balance_paise, credit_limit_paise, color_index, is_archived, sort_order, created_at, statement_day, due_day) VALUES (2, 'Coral', 'ICICI', 'CREDIT_CARD', -5000, 900000, 0, 1, 1, 8, 20, 8)")
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 10, true, *MnyboxdDatabase.MIGRATIONS)
        db.query("SELECT name, opening_balance_paise, color_index, created_at, last_digits FROM accounts WHERE id = 1").use {
            it.moveToFirst()
            assertEquals("Salary", it.getString(0))
            assertEquals(100000, it.getInt(1))
            assertEquals(3, it.getInt(2))
            assertEquals(7, it.getInt(3))
            assertEquals(true, it.isNull(4))
        }
        db.query("SELECT credit_limit_paise, statement_day, is_archived FROM accounts WHERE id = 2").use { it.moveToFirst(); assertEquals(900000, it.getInt(0)); assertEquals(20, it.getInt(1)); assertEquals(1, it.getInt(2)) }
        db.execSQL("UPDATE accounts SET last_digits = '1234 5678' WHERE id = 1")
        db.close()
    }

    private companion object { const val TEST_DB = "migration-test" }
}
