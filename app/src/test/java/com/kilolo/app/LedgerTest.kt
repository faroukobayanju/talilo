package com.kilolo.app

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerTest {
    private val payment = Transaction(
        id = "a",
        account = "Demo account A",
        amountKobo = 800_000,
        direction = Direction.INCOMING,
        timestamp = Instant.parse("2026-12-19T09:15:00Z")
    )
    private val outgoing = payment.copy(id = "out", direction = Direction.OUTGOING)
    private val otherPayment = payment.copy(id = "b", account = "Demo account B", amountKobo = 1_200_000)
    private val now = Instant.parse("2026-12-19T13:00:00Z")

    @Test
    fun findsOnlyIncomingExactAmount() {
        val transactions = listOf(outgoing, otherPayment, payment)

        assertEquals(listOf(payment), findIncoming(800_000, transactions))
        assertEquals(LedgerResult.PaymentFound(payment), lookupIncoming(800_000, transactions))
    }

    @Test
    fun retainsBothIncomingCandidatesForClarification() {
        val secondMatch = payment.copy(
            id = "second",
            account = "Demo account B",
            timestamp = Instant.parse("2026-12-19T11:30:00Z")
        )
        val transactions = listOf(payment, outgoing, secondMatch)
        val candidates = listOf(payment, secondMatch)

        assertEquals(candidates, findIncoming(800_000, transactions))
        assertEquals(LedgerResult.PaymentAmbiguous(800_000, candidates), lookupIncoming(800_000, transactions))
    }

    @Test
    fun returnsNoMatchForAbsentAmount() {
        val transactions = listOf(payment, outgoing, otherPayment)

        assertTrue(findIncoming(900_000, transactions).isEmpty())
        assertEquals(LedgerResult.PaymentNotFound(900_000), lookupIncoming(900_000, transactions))
    }

    @Test
    fun totalsIncomingPaymentsAcrossAccounts() {
        val transactions = listOf(payment, otherPayment)

        assertEquals(2_000_000L, totalIncomingToday(transactions, now))
        assertEquals(
            LedgerResult.DailyReceipts(LocalDate.of(2026, 12, 19), 2_000_000),
            dailyReceipts(transactions, now)
        )
    }

    @Test
    fun excludesOutgoingPaymentsFromDailyReceipts() {
        assertEquals(2_000_000L, totalIncomingToday(listOf(payment, otherPayment, outgoing), now))
        assertEquals(0L, totalIncomingToday(listOf(outgoing), now))
    }

    @Test
    fun usesLagosCalendarDayAcrossUtcMidnight() {
        val previousUtcDate = payment.copy(
            id = "previous-utc-date",
            timestamp = Instant.parse("2026-12-18T23:30:00Z")
        )
        val beforeStart = payment.copy(id = "before", timestamp = Instant.parse("2026-12-18T22:59:59Z"))
        val atStart = payment.copy(id = "start", timestamp = Instant.parse("2026-12-18T23:00:00Z"))
        val atEnd = payment.copy(id = "end", timestamp = Instant.parse("2026-12-19T23:00:00Z"))

        assertEquals(
            1_600_000L,
            totalIncomingToday(listOf(beforeStart, atStart, previousUtcDate, atEnd), now)
        )
    }

    @Test
    fun previewDataContainsOneMatchingPaymentAndTwentyThousandNairaInReceipts() {
        val transactions = DemoLedger.transactions

        assertEquals("demo-payment-a", findIncoming(DemoLedger.paymentAmountKobo, transactions).single().id)
        assertEquals(2_000_000L, totalIncomingToday(transactions, DemoLedger.snapshotTime))
    }
}
