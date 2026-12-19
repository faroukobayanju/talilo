package com.kilolo.app

import java.math.BigDecimal
import java.text.Normalizer

internal object VoiceIntent {
    private val accents = Regex("\\p{M}+")
    private val spaces = Regex("\\s+")
    private val questionPunctuation = Regex("[?!.]$")
    private val number = Regex("(?:[0-9]+|[0-9]{1,3}(?:,[0-9]{3})+)(?:\\.[0-9]{1,2})?")
    private val receiptsYoruba = "(?:wole|wo le|wo ile|de)"
    private val receiptsEnglish = "(?:come in|arrive|arrived|received|come through)"
    private val paymentYoruba = Regex(
        "(?:se )?(?:owo|isanwo) (.+?) (?:ti )?$receiptsYoruba"
    )
    private val paymentEnglish = Regex(
        "(?:did (?:the )?|has (?:the )?)(.+?) (?:payment|transfer) $receiptsEnglish"
    )
    private val demoPayment = Regex(
        "(?:se )?(?:owo|isanwo) naa (?:ti )?$receiptsYoruba|" +
            "(?:did|has) the (?:payment|transfer) $receiptsEnglish"
    )
    private val dailyTotal = Regex(
        "(?:elo|iye melo|bawo ni iye)(?: ni)?(?: o)? (?:$receiptsYoruba|gba) (?:loni+|oni+)|" +
            "how much (?:came in|arrived|was received) today"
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
            .replace(spaces, " ")
            .trim()
            .replace(questionPunctuation, "")
            .trimEnd()
        if (dailyTotal.matches(text)) {
            return dailyReceipts(DemoLedger.transactions, DemoLedger.snapshotTime)
        }

        val amount = if (demoPayment.matches(text)) {
            // Unqualified requests for "the payment" refer to the demo payment.
            DemoLedger.paymentAmountKobo
        } else {
            val request = paymentYoruba.matchEntire(text) ?: paymentEnglish.matchEntire(text)
                ?: return null
            parseNaira(request.groupValues[1]) ?: return null
        }
        return if (amount > 0) lookupIncoming(amount, DemoLedger.transactions) else null
    }

    private fun parseNaira(phrase: String): Long? {
        val amount = when {
            phrase.startsWith("₦") -> phrase.removePrefix("₦").trimStart()
            phrase.startsWith("naira ") -> phrase.removePrefix("naira ")
            phrase.endsWith(" naira") -> phrase.removeSuffix(" naira")
            else -> phrase
        }
        knownAmounts[amount]?.let { return it }
        if (!number.matches(amount)) return null
        return runCatching {
            BigDecimal(amount.replace(",", "")).movePointRight(2).longValueExact()
        }.getOrNull()
    }

    fun reply(result: LedgerResult?): String = when (result) {
        is LedgerResult.PaymentFound -> {
            val transaction = result.transaction
            val time = transaction.timestamp.atZone(LagosZone)
            val minute = time.minute.toString().padStart(2, '0')
            val account = transaction.account.substringAfterLast(' ')
            "Owó ${naira(transaction.amountKobo)} wọlé sí àpamọ́ àpẹẹrẹ $account ní aago ${time.hour}:$minute, ní àkókò Èkó."
        }
        is LedgerResult.PaymentAmbiguous ->
            "Mi ò lè fìdí ìsanwó kan ṣoṣo múlẹ̀. Ẹ wo àwọn ìsanwó tó bá iye náà mu nínú Talilo."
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
