package com.kilolo.app

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal val LagosZone: ZoneId = ZoneId.of("Africa/Lagos")

internal enum class Direction { INCOMING, OUTGOING }

internal data class Transaction(
    val id: String,
    val account: String,
    val amountKobo: Long,
    val direction: Direction,
    val timestamp: Instant
)

internal sealed interface LedgerResult {
    data class PaymentFound(val transaction: Transaction) : LedgerResult

    data class PaymentAmbiguous(
        val amountKobo: Long,
        val candidates: List<Transaction>
    ) : LedgerResult

    data class PaymentNotFound(val amountKobo: Long) : LedgerResult

    data class DailyReceipts(val date: LocalDate, val amountKobo: Long) : LedgerResult
}

internal fun findIncoming(amountKobo: Long, transactions: List<Transaction>): List<Transaction> =
    transactions.filter { it.direction == Direction.INCOMING && it.amountKobo == amountKobo }

internal fun lookupIncoming(amountKobo: Long, transactions: List<Transaction>): LedgerResult {
    val candidates = findIncoming(amountKobo, transactions)
    return when (candidates.size) {
        0 -> LedgerResult.PaymentNotFound(amountKobo)
        1 -> LedgerResult.PaymentFound(candidates.single())
        else -> LedgerResult.PaymentAmbiguous(amountKobo, candidates)
    }
}

internal fun totalIncomingToday(transactions: List<Transaction>, now: Instant): Long =
    dailyReceipts(transactions, now).amountKobo

internal fun dailyReceipts(transactions: List<Transaction>, now: Instant): LedgerResult.DailyReceipts {
    val date = now.atZone(LagosZone).toLocalDate()
    val start = date.atStartOfDay(LagosZone).toInstant()
    val end = date.plusDays(1).atStartOfDay(LagosZone).toInstant()

    val amount = transactions.asSequence()
        .filter { it.direction == Direction.INCOMING && it.timestamp >= start && it.timestamp < end }
        .fold(0L) { total, transaction -> Math.addExact(total, transaction.amountKobo) }

    return LedgerResult.DailyReceipts(date, amount)
}
