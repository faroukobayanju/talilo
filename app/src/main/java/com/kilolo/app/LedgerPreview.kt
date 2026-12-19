package com.kilolo.app

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private enum class PreviewQuestion { PAYMENT, DAILY_RECEIPTS }

@Composable
internal fun LedgerPreview() {
    var question by rememberSaveable { mutableStateOf(PreviewQuestion.PAYMENT) }
    val result = when (question) {
        PreviewQuestion.PAYMENT -> lookupIncoming(DemoLedger.paymentAmountKobo, DemoLedger.transactions)
        PreviewQuestion.DAILY_RECEIPTS -> dailyReceipts(DemoLedger.transactions, DemoLedger.snapshotTime)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(R.string.ledger_preview),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge
        )
        Text(stringResource(R.string.demo_accounts), style = MaterialTheme.typography.bodyMedium)
        Column {
            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = { question = PreviewQuestion.PAYMENT }
            ) {
                Text(stringResource(R.string.preview_payment_question, naira(DemoLedger.paymentAmountKobo)))
            }
            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = { question = PreviewQuestion.DAILY_RECEIPTS }
            ) {
                Text(stringResource(R.string.preview_total_question))
            }
        }
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Crossfade(
                targetState = result,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                label = "Ledger preview result"
            ) { currentResult ->
                Column(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LedgerResultContent(currentResult)
                }
            }
        }
    }
}

@Composable
internal fun LedgerResultContent(result: LedgerResult) {
    val locale = LocalConfiguration.current.locales[0]
    when (result) {
        is LedgerResult.PaymentFound -> {
            ResultTitle(R.string.payment_found)
            ResultAmount(result.transaction.amountKobo)
            val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
                .format(result.transaction.timestamp.atZone(LagosZone))
            Text(stringResource(R.string.payment_account_and_time, result.transaction.account, time))
        }
        is LedgerResult.PaymentAmbiguous -> {
            ResultTitle(R.string.payment_ambiguous)
            ResultAmount(result.amountKobo)
            val timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
            result.candidates.forEach { transaction ->
                val time = timeFormat.format(transaction.timestamp.atZone(LagosZone))
                Text(stringResource(R.string.payment_account_and_time, transaction.account, time))
            }
        }
        is LedgerResult.PaymentNotFound -> {
            ResultTitle(R.string.payment_not_found)
            ResultAmount(result.amountKobo)
        }
        is LedgerResult.DailyReceipts -> {
            ResultTitle(R.string.daily_receipts)
            ResultAmount(result.amountKobo)
            val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
                .format(result.date)
            Text(stringResource(R.string.receipts_lagos_date, date))
        }
    }
}

@Composable
private fun ResultTitle(resourceId: Int) {
    Text(
        stringResource(resourceId),
        modifier = Modifier.semantics { heading() },
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun ResultAmount(amountKobo: Long) {
    Text(
        naira(amountKobo),
        style = MaterialTheme.typography.displaySmall,
        fontWeight = FontWeight.Bold
    )
}

@Composable
private fun naira(amountKobo: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    val number = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }
        .format(BigDecimal.valueOf(amountKobo, 2))
    return stringResource(R.string.naira_amount, number)
}
