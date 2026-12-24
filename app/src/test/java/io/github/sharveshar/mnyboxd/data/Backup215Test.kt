// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.backup.BackupCodec
import io.github.sharveshar.mnyboxd.data.backup.BackupRepository
import io.github.sharveshar.mnyboxd.data.backup.BackupValidation
import io.github.sharveshar.mnyboxd.data.backup.BackupValidator
import io.github.sharveshar.mnyboxd.data.db.AttachmentEntity
import io.github.sharveshar.mnyboxd.data.repo.AccountInput
import io.github.sharveshar.mnyboxd.data.repo.AccountRepository
import io.github.sharveshar.mnyboxd.data.repo.RecurringInput
import io.github.sharveshar.mnyboxd.data.repo.RecurringRepository
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.data.repo.SplitRepository
import io.github.sharveshar.mnyboxd.data.repo.SplitShare
import io.github.sharveshar.mnyboxd.data.repo.TransactionRepository
import io.github.sharveshar.mnyboxd.data.repo.TripInput
import io.github.sharveshar.mnyboxd.data.repo.TripRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.RepeatEvery
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes

/** What 2.15 added comes back from a backup: repeating rules, trips, currencies, splits, photos. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Backup215Test {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    @get:Rule val tmp = TemporaryFolder()
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = LocalDate.of(2026, 12, 22).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private val password = "correct horse battery".toCharArray()

    @Test fun `round trip`() = runTest {
        val source = testDatabase()
        val sourceDir = tmp.newFolder("a")
        val bank = (AccountRepository(source) { now }.create(AccountInput("HDFC", "", AccountType.SAVINGS, 50_000_00, null, null, 1)) as WriteResult.Ok).id
        val food = source.categoryDao().getAll().single { it.key == "food" }.id
        val trip = (TripRepository(source, { now }).create(TripInput("Goa", "USD", LocalDate.of(2026, 12, 20))) as WriteResult.Ok).id
        val txs = TransactionRepository(source, { zone }, { now })
        val dinner = (txs.save(TransactionDraft(TransactionType.EXPENSE, 4_150_00, bank, categoryId = food, occurredAt = now, tripId = trip, foreignCurrency = "USD", foreignAmount = 50_00), "t1") as SaveResult.Saved).id
        SplitRepository(source, { zone }, { now }).save(TransactionDraft(TransactionType.EXPENSE, 900_00, bank, categoryId = food, occurredAt = now), "s1", listOf(SplitShare("Asha", 300_00), SplitShare("Ravi", 300_00)), null, "Pizza")
        RecurringRepository(source, { now }, { zone }).create(RecurringInput(TransactionType.EXPENSE, 15_000_00, bank, categoryId = food, description = "Rent", every = RepeatEvery.MONTHLY, start = LocalDate.of(2027, 1, 1)))
        val jpeg = ByteArray(5_000) { (it % 251).toByte() }
        File(sourceDir, "r1.jpg").writeBytes(jpeg)
        source.attachmentDao().insert(AttachmentEntity(transactionId = dinner, fileName = "r1.jpg", sizeBytes = jpeg.size.toLong(), createdAt = now))

        val snapshot = BackupRepository(source, sourceDir) { now }.snapshot()
        val decoded = BackupCodec.decrypt(BackupCodec.encrypt(snapshot, password, 100_000), password)
        val v = BackupValidator.validate(decoded)
        assertTrue(v.toString(), v is BackupValidation.Valid)

        val target = testDatabase()
        val targetDir = tmp.newFolder("b")
        File(targetDir, "stale.jpg").writeBytes(byteArrayOf(1))
        BackupRepository(target, targetDir).restore(v as BackupValidation.Valid)

        assertEquals(source.transactionDao().getAll(), target.transactionDao().getAll())
        assertEquals(source.recurringDao().getAll(), target.recurringDao().getAll())
        assertEquals(source.tripDao().getAll(), target.tripDao().getAll())
        assertEquals(source.loanDao().getAll(), target.loanDao().getAll())
        assertEquals(2, target.loanDao().observeSplit("s1").first().size)
        assertEquals(source.attachmentDao().getAll(), target.attachmentDao().getAll())
        assertArrayEquals(jpeg, File(targetDir, "r1.jpg").readBytes())
        assertFalse("the phone's old photos go", File(targetDir, "stale.jpg").exists())
        source.close(); target.close()
    }

    @Test fun `a photo for a missing transaction, or with a path in its name, is refused`() = runTest {
        val db = testDatabase()
        val dir = tmp.newFolder("c")
        val bank = (AccountRepository(db) { now }.create(AccountInput("HDFC", "", AccountType.SAVINGS, 0, null, null, 1)) as WriteResult.Ok).id
        val food = db.categoryDao().getAll().single { it.key == "food" }.id
        val id = (TransactionRepository(db, { zone }, { now }).save(TransactionDraft(TransactionType.EXPENSE, 100_00, bank, categoryId = food, occurredAt = now), "x") as SaveResult.Saved).id
        File(dir, "p.jpg").writeBytes(byteArrayOf(1, 2, 3))
        db.attachmentDao().insert(AttachmentEntity(transactionId = id, fileName = "p.jpg", sizeBytes = 3, createdAt = now))
        val good = BackupRepository(db, dir) { now }.snapshot()
        val r = good.receipts!!.single()
        assertTrue(BackupValidator.validate(good.copy(receipts = listOf(r.copy(transactionId = 999)))) is BackupValidation.Invalid)
        assertTrue(BackupValidator.validate(good.copy(receipts = listOf(r.copy(fileName = "../../databases/x")))) is BackupValidation.Invalid)
        assertTrue(BackupValidator.validate(good.copy(transactions = good.transactions.map { it.copy(tripId = 5) })) is BackupValidation.Invalid)
        db.close()
    }
}
