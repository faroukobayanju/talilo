package com.kilolo.app

import java.time.Instant

internal object DemoLedger {
    const val paymentAmountKobo = 800_000L
    val snapshotTime: Instant = Instant.parse("2026-12-19T13:00:00Z")

    val transactions: List<Transaction> = listOf(
        Transaction(
            id = "demo-payment-a",
            account = "Demo account A",
            amountKobo = paymentAmountKobo,
            direction = Direction.INCOMING,
            timestamp = Instant.parse("2026-12-19T09:15:00Z")
        ),
        Transaction(
            id = "demo-payment-b",
            account = "Demo account B",
            amountKobo = 1_200_000L,
            direction = Direction.INCOMING,
            timestamp = Instant.parse("2026-12-19T11:30:00Z")
        ),
        Transaction(
            id = "demo-outgoing-a",
            account = "Demo account A",
            amountKobo = paymentAmountKobo,
            direction = Direction.OUTGOING,
            timestamp = Instant.parse("2026-12-19T12:00:00Z")
        )
    )
}
