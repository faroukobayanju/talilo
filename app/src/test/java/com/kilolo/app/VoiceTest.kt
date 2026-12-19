package com.kilolo.app

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTest {
    @Test
    fun resolvesTheRehearsalQuestionsToThePreviewLedger() {
        val payment = VoiceIntent.resolve("Ṣé owó ẹgbẹ̀rún mẹ́jọ wọlé?") as LedgerResult.PaymentFound
        assertEquals(800_000L, payment.transaction.amountKobo)
        assertEquals("Demo account A", payment.transaction.account)
        assertEquals(payment, VoiceIntent.resolve("Ṣé owó náà ti wọlé?"))
        assertEquals(payment, VoiceIntent.resolve("Did the ₦8,000 payment arrive?"))
        assertTrue(VoiceIntent.reply(payment).contains("ẹgbẹ̀rún mẹ́jọ"))
        assertTrue(VoiceIntent.reply(payment).contains("10:15"))

        val total = VoiceIntent.resolve("Èló ni ó wọlé lónìí?") as LedgerResult.DailyReceipts
        assertEquals(2_000_000L, total.amountKobo)
        assertEquals(dailyReceipts(DemoLedger.transactions, DemoLedger.snapshotTime), total)
        assertTrue(VoiceIntent.reply(total).contains("ọjọ́ àpẹẹrẹ"))
    }

    @Test
    fun handlesMissingPaymentsAndDeclinesUnsupportedOrAmbiguousWording() {
        assertEquals(LedgerResult.PaymentNotFound(500_050L), VoiceIntent.resolve("Did the ₦5,000.50 payment arrive?"))
        assertNull(VoiceIntent.resolve("Did the 8000 or 12000 payment arrive?"))
        assertNull(VoiceIntent.resolve("How much came in yesterday?"))
        assertNull(VoiceIntent.resolve("Send ₦8,000"))
        assertNull(VoiceIntent.resolve("Did the fourteen thousand payment arrive?"))
        assertNull(VoiceIntent.resolve("Did the ₦8,000.999 payment arrive?"))
    }

    @Test
    fun declinesUnsupportedCurrenciesAndMixedScaleAmounts() {
        val amount = LedgerResult.PaymentNotFound(500_050L)
        assertEquals(amount, VoiceIntent.resolve("Did the 5,000.50 naira payment arrive?"))
        assertEquals(amount, VoiceIntent.resolve("Ṣé owó náírà 5,000.50 wọlé?"))
        assertNull(VoiceIntent.resolve("Did the $8,000 payment arrive?"))
        assertNull(VoiceIntent.resolve("Did the 8,000 USD transfer arrive?"))
        assertNull(VoiceIntent.resolve("Did the ₦8 thousand payment arrive?"))
        assertNull(VoiceIntent.resolve("Ṣé owó ẹgbẹ̀rún 8 wọlé?"))
        assertNull(VoiceIntent.resolve("Did the -8,000 payment arrive?"))
    }

    @Test
    fun declinesQualifiedRequestsWithoutReturningAnotherAccountsResults() {
        assertNull(VoiceIntent.resolve("Did the ₦8,000 payment arrive in Demo account B?"))
        assertNull(VoiceIntent.resolve("Did the savings ₦8,000 payment arrive?"))
        assertNull(VoiceIntent.resolve("Ṣé owó ẹgbẹ̀rún mẹ́jọ wọlé sí àpamọ́ B?"))
        assertNull(VoiceIntent.resolve("How much came in today to Demo account B?"))
    }

    @Test
    fun isolatesBoundedAudioAcrossPartialReads() {
        val results = mutableListOf<Utterance>()
        val wake = UtteranceSegmenter.wake()
        val shortSequence = ShortArray(320 * 35) { if (it in 320 * 8 until 320 * 18) 1200 else 0 }
        shortSequence.asList().chunked(137).forEach {
            wake.accept(it.toShortArray(), it.size, results::add)
        }
        val utterance = results.single() as Utterance.Spoken
        assertEquals(320 * 17, utterance.samples.size)

        results.clear()
        val longSpeech = ShortArray(320 * 200) { 1200 }
        wake.accept(longSpeech, longSpeech.size, results::add)
        assertEquals(listOf(Utterance.Rejected), results)

        results.clear()
        val command = UtteranceSegmenter.command()
        val silence = ShortArray(320 * 150)
        command.accept(silence, silence.size, results::add)
        assertEquals(listOf(Utterance.TimedOut), results)
    }

    @Test
    fun comparesSpectralTemplatesAndRejectsEnrolledNearMisses() {
        val positive = WakeFeatures.extract(tone(410, 700, 2500))
        val second = WakeFeatures.extract(tone(415, 695, 1900))
        val third = WakeFeatures.extract(tone(408, 705, 2200))
        val negative = WakeFeatures.extract(tone(1300, 2000, 2200))
        val otherNegative = WakeFeatures.extract(tone(300, 1300, 2400))
        val profile = WakeProfile.build(listOf(positive, second, third, negative, otherNegative))
        assertNotNull(profile)
        requireNotNull(profile)
        assertTrue(profile.matches(WakeFeatures.extract(tone(413, 703, 2000))))
        assertFalse(profile.matches(negative))
        assertFalse(profile.matches(otherNegative))
        assertNull(WakeProfile.build(listOf(positive, second, third, positive, negative)))
    }

    @Test
    fun encodesCanonicalMonoPcmWave() {
        val encoded = VoiceBridge.wave(shortArrayOf(42, -128))
        val bytes = ByteBuffer.wrap(encoded).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(48, encoded.size)
        assertEquals("RIFF", encoded.decodeToString(0, 4))
        assertEquals(40, bytes.getInt(4))
        assertEquals(16_000, bytes.getInt(24))
        assertEquals(4, bytes.getInt(40))
        assertEquals(42, bytes.getShort(44).toInt())
        assertEquals(-128, bytes.getShort(46).toInt())
    }

    private fun tone(first: Int, second: Int, amplitude: Int): ShortArray = ShortArray(9600) {
        val frequency = if (it < 4800) first else second
        (amplitude * sin(it * 2.0 * PI * frequency / 16_000)).toInt().toShort()
    }
}
