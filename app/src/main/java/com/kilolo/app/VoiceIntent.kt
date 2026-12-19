package com.kilolo.app

import java.math.BigDecimal
import java.text.Normalizer

internal object VoiceIntent {
    private val accents = Regex("\\p{M}+")
    private val punctuation = Regex("[^a-z0-9₦., ]+")
    private val spaces = Regex("\\s+")
    private val number = Regex("(?<![a-z0-9.,])\\d+(?:,\\d{3})*(?:\\.\\d{1,2})?(?![a-z0-9]|[.,]\\d)")
    private val date = Regex("\\b(l?oni+|today)\\b")
    private val total = Regex("\\b(bawo ni iye|elo|iye melo|how much|total)\\b")
    private val received = Regex("\\b(wole|wo le|wo ile|gba|de|came in|arrive[d]?|receive[d]?)\\b")
    private val payment = Regex("\\b(owo|isanwo|payment|transfer)\\b")
    private val unsupported = Regex("\\b(ana|ola|yesterday|tomorrow|week|month|balance|send|ranse|san|outgoing|ko|never)\\b")
    private val demoPayment = Regex(
        "se (owo|isanwo) naa (ti )?(wole|wo le|de)|did the (payment|transfer) (come in|arrive)"
    )
    private val knownAmounts = mapOf(
        "egberun mejo" to 800_000L,
        "egberun mejila" to 1_200_000L,
        "eight thousand" to 800_000L,
        "twelve thousand" to 1_200_000L
    )

    fun resolve(transcript: String): LedgerResult? {
        val text = Normalizer.normalize(transcript.lowercase(), Normalizer.Form.NFD)
            .replace(accents, "")
            .replace(punctuation, " ")
            .replace(spaces, " ")
            .trim()
        if (unsupported.containsMatchIn(text)) return null
        val amounts = number.findAll(text).map { it.value.replace(",", "") }.toList()
        val words = knownAmounts.filterKeys { Regex("\\b${it}\\b").containsMatchIn(text) }.values
        if (total.containsMatchIn(text) && date.containsMatchIn(text) &&
            received.containsMatchIn(text) && amounts.isEmpty() && words.isEmpty()
        ) {
            return dailyReceipts(DemoLedger.transactions, DemoLedger.snapshotTime)
        }
        if (!received.containsMatchIn(text) || !payment.containsMatchIn(text) ||
            total.containsMatchIn(text) || amounts.size + words.size > 1
        ) return null
        val amount = when {
            amounts.isNotEmpty() -> runCatching {
                BigDecimal(amounts.single()).movePointRight(2).longValueExact()
            }.getOrNull() ?: return null
            words.isNotEmpty() -> words.single()
            else -> {
                // The two unqualified rehearsal requests refer to the demo payment.
                if (!demoPayment.matches(text.trimEnd('.', ','))) return null
                DemoLedger.paymentAmountKobo
            }
        }
        return if (amount > 0) lookupIncoming(amount, DemoLedger.transactions) else null
    }

    fun reply(result: LedgerResult?): String = when (result) {
        is LedgerResult.PaymentFound -> {
            val transaction = result.transaction
            val time = transaction.timestamp.atZone(LagosZone)
            val minute = time.minute.toString().padStart(2, '0')
            val account = transaction.account.substringAfterLast(' ')
            "Owó ${naira(transaction.amountKobo)} wọlé sí àpamọ́ àpẹẹrẹ $account ní aago ${time.hour}:$minute, ní àkókò Èkó."
        }
        is LedgerResult.PaymentAmbiguous -> "Mo rí owó ${naira(result.amountKobo)} ju ẹyọ kan lọ. Èwo ni ẹ ń béèrè?"
        is LedgerResult.PaymentNotFound -> "Mi ò rí owó ${naira(result.amountKobo)} nínú àwọn àpamọ́ àpẹẹrẹ."
        is LedgerResult.DailyReceipts -> "Owó ${naira(result.amountKobo)} ló wọlé ní ọjọ́ àpẹẹrẹ."
        null -> "Ẹ jọ̀wọ́, ẹ tún ìbéèrè yín sọ."
    }

    private fun naira(kobo: Long): String = when (kobo) {
        800_000L -> "náírà ẹgbẹ̀rún mẹ́jọ"
        1_200_000L -> "náírà ẹgbẹ̀rún méjìlá"
        2_000_000L -> "náírà ẹgbẹ̀rún ogún"
        else -> "náírà ${BigDecimal.valueOf(kobo, 2).stripTrailingZeros().toPlainString()}"
    }
}
