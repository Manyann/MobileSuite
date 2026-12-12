package com.oscillopro.app.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class DspTest {

    private val sr = 48000

    private fun sine(freq: Double, amp: Float, n: Int, phaseDeg: Double = 0.0) =
        FloatArray(n) { (amp * sin(2 * PI * freq * it / sr + phaseDeg * PI / 180)).toFloat() }

    private fun square(freq: Double, duty: Double, n: Int) =
        FloatArray(n) { val ph = (it * freq / sr) % 1.0; if (ph < duty) 1f else -1f }

    @Test fun ringBufferWrapsAndKeepsLatest() {
        val rb = MultiChannelRingBuffer(2, 10)
        val inter = FloatArray(30) { it.toFloat() } // 15 trames stéréo
        rb.write(inter, 15, 2)
        val out = arrayOf(FloatArray(10), FloatArray(10))
        val (start, n) = rb.latest(10, out)
        assertEquals(5L, start)
        assertEquals(10, n)
        assertEquals(10f, out[0][0]) // trame 5, canal 0 -> 10
        assertEquals(29f, out[1][9])
    }

    @Test fun ringBufferMonoDuplicates() {
        val rb = MultiChannelRingBuffer(2, 8)
        rb.write(floatArrayOf(1f, 2f, 3f), 3, 1)
        val out = arrayOf(FloatArray(8), FloatArray(8))
        rb.latest(3, out)
        assertEquals(3f, out[1][2])
    }

    @Test fun amplitudeOfSine() {
        val x = sine(1000.0, 0.5f, sr / 10)
        val m = Measurements.amplitude(x, 0, x.size)
        assertEquals(1.0f, m.vpp, 0.01f)
        assertEquals(0.5f / kotlin.math.sqrt(2f), m.vRms, 0.005f)
        assertEquals(0f, m.vMean, 0.005f)
    }

    @Test fun frequencyOfSine() {
        for (f in listOf(50.0, 440.0, 1234.5, 10000.0)) {
            val x = sine(f, 0.8f, sr / 5)
            val m = Measurements.measure(x, 0, x.size, 0, x.size, sr)
            assertEquals(f, m.frequency, f * 0.002)
        }
    }

    @Test fun dutyCycleOfSquare() {
        val x = square(500.0, 0.25, sr / 5)
        val m = Measurements.measure(x, 0, x.size, 0, x.size, sr)
        assertEquals(500.0, m.frequency, 1.0)
        assertEquals(0.25, m.dutyCycle, 0.01)
    }

    @Test fun phaseBetweenChannels() {
        val a = sine(1000.0, 1f, sr / 10)
        val b = sine(1000.0, 1f, sr / 10, phaseDeg = -90.0) // CH2 en retard de 90°
        val m1 = Measurements.measure(a, 0, a.size, 0, a.size, sr)
        val m2 = Measurements.measure(b, 0, b.size, 0, b.size, sr)
        val ph = Measurements.phase(a, b, 0, a.size, m1, m2, sr)
        assertEquals(90.0, ph, 2.0)
    }

    @Test fun riseTimeOfRamp() {
        // Rampe de -1 à 1 en 100 échantillons, puis plateau
        val x = FloatArray(1000) { i -> when { i < 200 -> -1f; i < 300 -> -1f + 2f * (i - 200) / 100f; else -> 1f } }
        val amp = Measurements.amplitude(x, 0, x.size)
        val rt = Measurements.edgeTime(x, 0, x.size, amp, rising = true)
        assertEquals(80.0, rt, 1.0)
    }

    @Test fun triggerFindsLastRisingEdge() {
        val x = sine(1000.0, 1f, 4800) // 48 échantillons par période
        val t = TriggerDetector.findLast(x, 0, x.size, 0f, 0.05f, TriggerSlope.RISING)
        assertTrue(t > 0)
        // Les fronts montants à 0 sont aux multiples de 48 échantillons
        val r = t % 48.0
        assertTrue("reste=$r", r < 0.5 || r > 47.5)
        assertTrue(t > 4800 - 49)
    }

    @Test fun triggerFallingAndLevel() {
        val x = sine(1000.0, 1f, 4800)
        val t = TriggerDetector.findLast(x, 0, x.size, 0.5f, 0.05f, TriggerSlope.FALLING)
        val v = x[t.toInt()]
        assertTrue(v >= 0.5f && v <= 0.65f)
        assertTrue(x[t.toInt() + 1] < x[t.toInt()])
    }

    @Test fun triggerIgnoresNoiseThanksToHysteresis() {
        // Petit bruit autour de 0 : pas de déclenchement avec hystérésis 0.1
        val x = FloatArray(1000) { if (it % 2 == 0) 0.01f else -0.01f }
        val t = TriggerDetector.findLast(x, 0, x.size, 0f, 0.1f, TriggerSlope.RISING)
        assertEquals(-1.0, t, 0.0)
    }

    @Test fun decimatorEnvelopeKeepsPeaks() {
        val x = FloatArray(10000) { if (it == 5000) 3f else 0f }
        val tr = Decimator.build(x, x.size, 0.0, 10000.0, 100)
        assertTrue(tr.envelope)
        var mx = 0f
        for (k in 0 until tr.count) mx = maxOf(mx, tr.points[3 * k + 2])
        assertEquals(3f, mx)
    }

    @Test fun decimatorRawMode() {
        val x = FloatArray(100) { it.toFloat() }
        val tr = Decimator.build(x, x.size, 10.0, 20.0, 500)
        assertTrue(!tr.envelope)
        assertEquals(0f, tr.points[2 * 1], 1e-6f) // indice 10 -> x=0
    }
}
