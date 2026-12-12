package com.oscillopro.app.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.oscillopro.app.audio.AudioEngine
import com.oscillopro.app.audio.EngineStatus
import com.oscillopro.app.audio.InputDevice
import com.oscillopro.app.data.Coupling
import com.oscillopro.app.data.DisplayMode
import com.oscillopro.app.data.Exporter
import com.oscillopro.app.data.MathOp
import com.oscillopro.app.data.Prefs
import com.oscillopro.app.data.SavedTrace
import com.oscillopro.app.data.ScopeSettings
import com.oscillopro.app.data.Steps
import com.oscillopro.app.data.TraceStore
import com.oscillopro.app.dsp.Capture
import com.oscillopro.app.dsp.ChannelMeasurements
import com.oscillopro.app.dsp.Decimator
import com.oscillopro.app.dsp.FrequencyAverager
import com.oscillopro.app.dsp.Measurements
import com.oscillopro.app.dsp.Trace
import com.oscillopro.app.dsp.TriggerDetector
import com.oscillopro.app.dsp.TriggerMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class RunState { RUNNING, WAITING_SINGLE, STOPPED }

/** Tout ce que l'écran doit dessiner pour une image. */
class DisplayFrame(
    /** CH1, CH2, MATH. */
    val traces: Array<Trace?>,
    val reference: Trace?,
    /** Paires (x, y) pour le mode XY. */
    val xy: FloatArray?,
    val windowSec: Double,
    val sampleRate: Int,
    val triggered: Boolean,
    val measurements: Array<ChannelMeasurements>,
    val avgFrequency: DoubleArray,
    val phaseDeg: Double,
    val status: String,
)

/** Curseurs en fractions d'écran (0..1). */
data class Cursors(val t1: Float = 0.3f, val t2: Float = 0.7f, val v1: Float = 0.3f, val v2: Float = 0.7f)

class ScopeViewModel(app: Application) : AndroidViewModel(app) {

    private val engine = AudioEngine(app)
    private val prefs = Prefs(app)
    private val store = TraceStore(app)

    private val _settings = MutableStateFlow(prefs.load())
    val settings: StateFlow<ScopeSettings> = _settings.asStateFlow()

    private val _frame = MutableStateFlow<DisplayFrame?>(null)
    val frame: StateFlow<DisplayFrame?> = _frame.asStateFlow()

    private val _runState = MutableStateFlow(RunState.RUNNING)
    val runState: StateFlow<RunState> = _runState.asStateFlow()

    private val _cursors = MutableStateFlow(Cursors())
    val cursors: StateFlow<Cursors> = _cursors.asStateFlow()

    private val _engineStatus = MutableStateFlow(EngineStatus())
    val engineStatus: StateFlow<EngineStatus> = _engineStatus.asStateFlow()

    private val _saved = MutableStateFlow<List<SavedTrace>>(emptyList())
    val saved: StateFlow<List<SavedTrace>> = _saved.asStateFlow()

    private val _inputs = MutableStateFlow<List<InputDevice>>(emptyList())
    val inputs: StateFlow<List<InputDevice>> = _inputs.asStateFlow()

    private val _reference = MutableStateFlow<Capture?>(null)
    val reference: StateFlow<Capture?> = _reference.asStateFlow()
    private var referenceStart = 0.0

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    /** Nom de la trace rappelée affichée (null = acquisition en direct). */
    private val _recalledName = MutableStateFlow<String?>(null)
    val recalledName: StateFlow<String?> = _recalledName.asStateFlow()

    // --- État d'acquisition (thread d'acquisition uniquement) ---
    private var work: Array<FloatArray> = arrayOf(FloatArray(0), FloatArray(0))
    private var mathWork = FloatArray(0)
    private var lastTrigAbs = -1L
    private var lastTrigTime = 0L
    private var armAbs = 0L
    private val averagers = arrayOf(FrequencyAverager(), FrequencyAverager())

    // --- Mode arrêt ---
    @Volatile private var stopped: Capture? = null
    @Volatile private var stopViewStart = 0.0

    private var loopJob: Job? = null
    private var engineJob: Job? = null
    private var permissionGranted = false
    private var engineActive = false

    init {
        refreshSaved()
    }

    // ======================================================================
    // Cycle de vie
    // ======================================================================

    fun onPermissionGranted() {
        permissionGranted = true
        restartEngine()
    }

    fun onForeground() {
        if (permissionGranted && !engineActive) restartEngine()
    }

    fun onBackground() {
        engineActive = false
        engineJob?.cancel()
        loopJob?.cancel()
        engine.stop()
        _engineStatus.value = engine.status
        prefs.save(_settings.value)
    }

    private fun restartEngine() {
        if (!permissionGranted) return
        val s = _settings.value
        engineActive = true
        loopJob?.cancel()
        val previous = engineJob
        engineJob = viewModelScope.launch(Dispatchers.Default) {
            previous?.cancel()
            previous?.join()
            engine.start(s.sampleRate, s.stereo, s.source, s.deviceId, s.bufferSeconds)
            _inputs.value = engine.listInputs()
            lastTrigAbs = -1L
            // Laisse le thread audio démarrer
            delay(150)
            _engineStatus.value = engine.status
            engine.status.error?.let { _messages.tryEmit(it) }
            startLoop()
        }
    }

    private fun startLoop() {
        loopJob?.cancel()
        loopJob = viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                val t0 = SystemClock.uptimeMillis()
                try {
                    if (_runState.value != RunState.STOPPED) tickLive()
                } catch (e: Exception) {
                    _messages.tryEmit("Erreur : ${e.message}")
                }
                _engineStatus.value = engine.status
                val spent = SystemClock.uptimeMillis() - t0
                delay(max(4L, FRAME_MS - spent))
            }
        }
    }

    override fun onCleared() {
        engine.stop()
        prefs.save(_settings.value)
    }

    // ======================================================================
    // Acquisition en direct
    // ======================================================================

    private fun windowSamples(s: ScopeSettings, sr: Int, cap: Int): Double =
        (s.timePerDiv * ScopeSettings.H_DIVS * sr).coerceIn(16.0, cap.toDouble())

    private fun tickLive() {
        val st = engine.status
        val sr = st.sampleRate
        if (!st.running || sr <= 0) return
        val buf = engine.buffer
        val s = _settings.value
        val n = windowSamples(s, sr, buf.capacity)
        val nInt = ceil(n).toInt()
        val pre = s.trigger.position * n
        val post = n - pre
        val search = max(nInt, sr / 20)
        val want = min(buf.capacity, nInt + search)
        if (work[0].size < want) work = arrayOf(FloatArray(want), FloatArray(want))
        val (startAbs, got) = buf.latest(want, work)
        if (got < 16) return

        // Calibration / sonde / inversion
        for (c in 0..1) {
            val g = s.ch(c).gain
            if (g != 1f) {
                val a = work[c]
                for (i in 0 until got) a[i] *= g
            }
        }
        val offsets = FloatArray(2) { c -> if (s.ch(c).coupling == Coupling.AC) Decimator.mean(work[c], 0, got) else 0f }

        val mode = s.trigger.mode
        val isWaitingSingle = _runState.value == RunState.WAITING_SINGLE
        val roll = mode == TriggerMode.AUTO && !isWaitingSingle && n / sr > ROLL_THRESHOLD_SEC
        var trig = -1.0
        if (!roll) {
            val src = s.trigger.source.coerceIn(0, 1)
            val holdoffSamples = (s.trigger.holdoff * sr).toInt()
            var minIndex = 0
            if (lastTrigAbs >= 0 && holdoffSamples > 0) minIndex = (lastTrigAbs + holdoffSamples - startAbs).toInt()
            if (isWaitingSingle) minIndex = max(minIndex, (armAbs - startAbs).toInt())
            val from = max(1, ceil(pre).toInt())
            val to = got - ceil(post).toInt()
            if (to > from) {
                trig = TriggerDetector.findLast(
                    work[src], from, to,
                    level = s.trigger.level + offsets[src],
                    hysteresis = s.trigger.hysteresis * s.ch(src).voltsPerDiv,
                    slope = s.trigger.slope,
                    minIndex = minIndex.coerceAtLeast(0),
                    holdoffSamples = holdoffSamples,
                )
            }
        }

        val now = SystemClock.uptimeMillis()
        val windowStart: Double
        val triggered: Boolean
        if (trig >= 0) {
            lastTrigAbs = startAbs + trig.toLong()
            lastTrigTime = now
            windowStart = trig - pre
            triggered = true
        } else {
            if (isWaitingSingle || mode == TriggerMode.NORMAL || mode == TriggerMode.SINGLE) {
                // Rien de nouveau : on garde l'image précédente, on met juste à jour le statut
                _frame.value?.let { f -> if (f.status != STATUS_WAIT) _frame.value = f.withStatus(STATUS_WAIT) }
                return
            }
            val autoTimeout = max(AUTO_TIMEOUT_MS, (2000 * n / sr).toLong())
            if (!roll && now - lastTrigTime < autoTimeout) return
            windowStart = got - n
            triggered = false
        }

        val status = when {
            isWaitingSingle -> "Single ✓"
            roll -> "Roll"
            triggered -> "Trig'd"
            else -> "Auto"
        }
        val frame = buildFrame(work, got, sr, windowStart, n, offsets, s, triggered, status)
        if (_runState.value == RunState.STOPPED) return // arrêt demandé pendant le calcul
        _frame.value = frame

        if (isWaitingSingle && triggered) {
            // Capture unique : on fige tout le tampon courant pour pouvoir naviguer dedans
            val copy = Array(2) { c -> work[c].copyOf(got) }
            stopped = Capture(copy, got, sr, trig, calibrated = BooleanArray(2) { s.ch(it).calibrated })
            stopViewStart = windowStart
            _recalledName.value = null
            _runState.value = RunState.STOPPED
            renderStopped()
        }
    }

    private fun DisplayFrame.withStatus(st: String) = DisplayFrame(
        traces, reference, xy, windowSec, sampleRate, triggered, measurements, avgFrequency, phaseDeg, st
    )

    private fun buildFrame(
        data: Array<FloatArray>,
        len: Int,
        sr: Int,
        start: Double,
        n: Double,
        offsets: FloatArray,
        s: ScopeSettings,
        triggered: Boolean,
        status: String,
    ): DisplayFrame {
        val cols = COLUMNS
        val traces = arrayOfNulls<Trace>(3)
        for (c in 0..1) if (s.ch(c).enabled) traces[c] = Decimator.build(data[c], len, start, n, cols, offsets[c])

        val viewFrom = max(0, floor(start).toInt())
        val viewTo = min(len, ceil(start + n).toInt())

        if (s.math != MathOp.OFF && viewTo > viewFrom) {
            val m = viewTo - viewFrom
            if (mathWork.size < m) mathWork = FloatArray(m)
            val a = data[0]
            val b = data[1]
            for (k in 0 until m) {
                val i = viewFrom + k
                val x = a[i] - offsets[0]
                val y = b[i] - offsets[1]
                mathWork[k] = when (s.math) {
                    MathOp.ADD -> x + y
                    MathOp.SUB -> x - y
                    MathOp.MUL -> x * y
                    MathOp.OFF -> 0f
                }
            }
            traces[2] = Decimator.build(mathWork, m, start - viewFrom, n, cols, 0f)
        }

        val xy = if (s.displayMode == DisplayMode.XY)
            Decimator.buildXY(data[0], data[1], len, start, n, XY_POINTS, offsets[0], offsets[1]) else null

        // Mesures : amplitude sur la fenêtre visible, temps sur au moins 100 ms
        val minTiming = sr / 10
        val tFrom = max(0, min(viewFrom, viewTo - minTiming))
        val tTo = if (viewTo - tFrom < minTiming) min(len, tFrom + minTiming) else viewTo
        val meas = Array(2) { c ->
            if (!s.ch(c).enabled || viewTo - viewFrom < 2) ChannelMeasurements()
            else shift(Measurements.measure(data[c], viewFrom, viewTo, tFrom, tTo, sr), offsets[c])
        }
        val avg = DoubleArray(2) { c -> averagers[c].update(meas[c].frequency) }
        val phase = if (s.ch(0).enabled && s.ch(1).enabled)
            Measurements.phase(data[0], data[1], tFrom, tTo, meas[0], meas[1], sr) else Double.NaN

        val ref = _reference.value?.let { r ->
            val nRef = n / sr * r.sampleRate
            val rs = if (r.triggerIndex >= 0) r.triggerIndex - s.trigger.position * nRef else referenceStart
            val off = if (s.ch(0).coupling == Coupling.AC) Decimator.mean(r.channels[0], 0, r.length) else 0f
            Decimator.build(r.channels[0], r.length, rs, nRef, cols, off)
        }

        return DisplayFrame(traces, ref, xy, n / sr, sr, triggered, meas, avg, phase, status)
    }

    private fun shift(m: ChannelMeasurements, off: Float): ChannelMeasurements {
        if (off == 0f) return m
        val mean = m.vMean - off
        return m.copy(
            vMax = m.vMax - off,
            vMin = m.vMin - off,
            vMean = mean,
            vRms = sqrt(m.vRmsAc * m.vRmsAc + mean * mean),
        )
    }

    // ======================================================================
    // Mode arrêt (navigation dans la mémoire)
    // ======================================================================

    private fun renderStopped() {
        val cap = stopped ?: return
        val s = _settings.value
        val n = (s.timePerDiv * ScopeSettings.H_DIVS * cap.sampleRate).coerceIn(16.0, max(16, cap.length).toDouble())
        val offsets = FloatArray(2) { c ->
            if (c < cap.channelCount && s.ch(c).coupling == Coupling.AC) Decimator.mean(cap.channels[c], 0, cap.length) else 0f
        }
        val data = if (cap.channelCount >= 2) cap.channels else arrayOf(cap.channels[0], cap.channels[0])
        val name = _recalledName.value
        _frame.value = buildFrame(data, cap.length, cap.sampleRate, stopViewStart, n, offsets, s, cap.triggerIndex >= 0,
            if (name != null) "Rappel" else "Stop")
    }

    private fun currentWindowSamples(): Double {
        val cap = stopped
        val s = _settings.value
        val sr = cap?.sampleRate ?: engine.status.sampleRate.takeIf { it > 0 } ?: s.sampleRate
        return s.timePerDiv * ScopeSettings.H_DIVS * sr
    }

    // ======================================================================
    // Commandes utilisateur
    // ======================================================================

    fun toggleRun() {
        when (_runState.value) {
            RunState.RUNNING -> stop()
            else -> run()
        }
    }

    fun run() {
        stopped = null
        _recalledName.value = null
        averagers.forEach { it.reset() }
        _runState.value = RunState.RUNNING
        if (s().trigger.mode == TriggerMode.SINGLE) single()
    }

    fun stop() {
        if (_runState.value == RunState.STOPPED) return
        val st = engine.status
        if (st.sampleRate <= 0) {
            _runState.value = RunState.STOPPED; return
        }
        val buf = engine.buffer
        val s = _settings.value
        val len = buf.available()
        val data = arrayOf(FloatArray(len), FloatArray(len))
        val (startAbs, got) = buf.latest(len, data)
        for (c in 0..1) {
            val g = s.ch(c).gain
            if (g != 1f) for (i in 0 until got) data[c][i] *= g
        }
        val n = windowSamples(s, st.sampleRate, buf.capacity)
        val trigIdx = if (lastTrigAbs >= startAbs) (lastTrigAbs - startAbs).toDouble() else -1.0
        val start = if (trigIdx >= 0 && trigIdx + (1 - s.trigger.position) * n <= got) trigIdx - s.trigger.position * n else got - n
        stopped = Capture(data, got, st.sampleRate, trigIdx, calibrated = BooleanArray(2) { s.ch(it).calibrated })
        stopViewStart = start
        _runState.value = RunState.STOPPED
        renderStopped()
    }

    /** Arme une acquisition unique : se fige au prochain déclenchement. */
    fun single() {
        stopped = null
        _recalledName.value = null
        armAbs = engine.buffer.totalWritten
        _runState.value = RunState.WAITING_SINGLE
    }

    private fun s() = _settings.value

    private fun update(f: (ScopeSettings) -> ScopeSettings) {
        val old = _settings.value
        val new = f(old)
        if (new == old) return
        _settings.value = new
        val engineChanged = old.sampleRate != new.sampleRate || old.stereo != new.stereo ||
            old.source != new.source || old.deviceId != new.deviceId || old.bufferSeconds != new.bufferSeconds
        if (engineChanged) {
            run()
            restartEngine()
        }
        if (old.trigger.mode != new.trigger.mode) {
            if (new.trigger.mode == TriggerMode.SINGLE) single()
            else if (_runState.value == RunState.WAITING_SINGLE) _runState.value = RunState.RUNNING
        }
        if (_runState.value == RunState.STOPPED) renderStopped()
    }

    fun updateSettings(f: (ScopeSettings) -> ScopeSettings) = update(f)

    /** Change la base de temps (s/div), en conservant le point de déclenchement en mode arrêt. */
    fun setTimePerDiv(tdiv: Double) {
        val sr = stopped?.sampleRate ?: engine.status.sampleRate.takeIf { it > 0 } ?: s().sampleRate
        val minT = 16.0 / sr / ScopeSettings.H_DIVS
        val maxT = s().bufferSeconds.toDouble() / ScopeSettings.H_DIVS
        val t = tdiv.coerceIn(minT, maxT)
        if (stopped != null) {
            val oldN = currentWindowSamples()
            val anchor = stopViewStart + s().trigger.position * oldN
            val newN = t * ScopeSettings.H_DIVS * sr
            stopViewStart = anchor - s().trigger.position * newN
        }
        update { it.copy(timePerDiv = t) }
    }

    fun stepTimebase(dir: Int) = setTimePerDiv(Steps.step(s().timePerDiv, dir))

    fun setVoltsPerDiv(ch: Int, v: Float) = update { it.withChannel(ch) { c -> c.copy(voltsPerDiv = v.coerceIn(1e-5f, 1e4f)) } }
    fun stepVolts(ch: Int, dir: Int) = setVoltsPerDiv(ch, Steps.step(s().ch(ch).voltsPerDiv.toDouble(), dir).toFloat())
    fun setOffset(ch: Int, div: Float) = update { it.withChannel(ch) { c -> c.copy(offsetDiv = div.coerceIn(-4f, 4f)) } }

    /** Déplacement horizontal (fraction de l'écran) : seulement en mode arrêt. */
    fun panHorizontal(fraction: Float) {
        val cap = stopped ?: return
        val n = currentWindowSamples()
        stopViewStart = (stopViewStart - fraction * n).coerceIn(-n * 0.9, cap.length - n * 0.1)
        renderStopped()
    }

    fun setCursors(c: Cursors) {
        _cursors.value = c
    }

    fun setTriggerLevel(level: Float) = update { it.copy(trigger = it.trigger.copy(level = level)) }

    /** Réglage automatique : V/div, base de temps et niveau de déclenchement. */
    fun autoset() {
        val st = engine.status
        val sr = st.sampleRate
        if (sr <= 0) return
        run()
        val len = min(engine.buffer.available(), sr / 5)
        if (len < 64) return
        val data = arrayOf(FloatArray(len), FloatArray(len))
        engine.buffer.latest(len, data)
        var s = _settings.value
        var freq = Double.NaN
        for (c in 0..1) {
            if (!s.ch(c).enabled) continue
            val g = s.ch(c).gain
            for (i in 0 until len) data[c][i] *= g
            val m = Measurements.measure(data[c], 0, len, 0, len, sr)
            if (!m.vpp.isNaN() && m.vpp > 0) {
                val vdiv = Steps.niceCeil(m.vpp / 6.0).toFloat()
                s = s.withChannel(c) { it.copy(voltsPerDiv = vdiv, offsetDiv = if (c == 0 || !s.ch(0).enabled) 0f else it.offsetDiv) }
            }
            if (freq.isNaN() && !m.frequency.isNaN()) {
                freq = m.frequency
                val mid = if (s.ch(c).coupling == Coupling.AC) 0f else (m.vMax + m.vMin) / 2
                s = s.copy(trigger = s.trigger.copy(source = c, level = mid, mode = TriggerMode.AUTO))
            }
        }
        val tdiv = if (!freq.isNaN() && freq > 0) Steps.niceCeil(3.0 / freq / ScopeSettings.H_DIVS) else 1e-3
        s = s.copy(timePerDiv = tdiv.coerceIn(16.0 / sr / ScopeSettings.H_DIVS, s.bufferSeconds.toDouble() / 10))
        _settings.value = s
        averagers.forEach { it.reset() }
        _messages.tryEmit(if (freq.isNaN()) "Autoset : aucun signal périodique détecté" else "Autoset : ${com.oscillopro.app.data.Format.freq(freq)}")
    }

    /** Calibration : l'utilisateur injecte un signal de [knownVpp] volts crête-à-crête sur [ch]. */
    fun calibrate(ch: Int, knownVpp: Float) {
        val sr = engine.status.sampleRate
        if (sr <= 0 || knownVpp <= 0f) return
        val len = min(engine.buffer.available(), sr / 2)
        val data = arrayOf(FloatArray(len), FloatArray(len))
        engine.buffer.latest(len, data)
        val raw = Measurements.amplitude(data[ch], 0, len).vpp
        if (raw.isNaN() || raw < 1e-5f) {
            _messages.tryEmit("Calibration impossible : signal trop faible")
            return
        }
        val c = s().ch(ch)
        val factor = knownVpp / (raw * c.probe)
        update { it.withChannel(ch) { x -> x.copy(calibration = factor, calibrated = true) } }
        prefs.save(_settings.value)
        _messages.tryEmit("CH${ch + 1} calibré : 1 pleine échelle = ${"%.4g".format(factor)} V")
    }

    fun resetCalibration(ch: Int) = update { it.withChannel(ch) { x -> x.copy(calibration = 1f, calibrated = false) } }

    // ======================================================================
    // Sauvegarde / rappel / référence
    // ======================================================================

    private fun captureForSave(): Pair<Capture, Double>? {
        stopped?.let { return it to stopViewStart }
        stop()
        val c = stopped ?: return null
        return c to stopViewStart
    }

    fun saveCurrent(name: String?) {
        val (cap, start) = captureForSave() ?: return
        val n = currentWindowSamples()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val t = store.save(cap, name?.takeIf { it.isNotBlank() } ?: store.defaultName(), start, n)
                refreshSaved()
                _messages.tryEmit("Enregistré : ${t.name}")
            } catch (e: Exception) {
                _messages.tryEmit("Échec de l'enregistrement : ${e.message}")
            }
        }
    }

    fun defaultTraceName() = store.defaultName()

    fun refreshSaved() {
        viewModelScope.launch(Dispatchers.IO) { _saved.value = store.list() }
    }

    fun recall(t: SavedTrace) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val l = store.load(t)
                stopped = l.capture
                stopViewStart = l.viewStart
                _recalledName.value = t.name
                _runState.value = RunState.STOPPED
                // Adapte la base de temps à la fenêtre enregistrée
                val tdiv = l.viewLength / l.capture.sampleRate / ScopeSettings.H_DIVS
                _settings.value = _settings.value.copy(timePerDiv = tdiv)
                renderStopped()
            } catch (e: Exception) {
                _messages.tryEmit("Lecture impossible : ${e.message}")
            }
        }
    }

    fun setAsReference(t: SavedTrace?) {
        if (t == null) {
            _reference.value = null
            if (_runState.value == RunState.STOPPED) renderStopped()
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val l = store.load(t)
                referenceStart = l.viewStart
                _reference.value = l.capture
                _messages.tryEmit("Référence : ${t.name}")
                if (_runState.value == RunState.STOPPED) renderStopped()
            } catch (e: Exception) {
                _messages.tryEmit("Lecture impossible : ${e.message}")
            }
        }
    }

    fun delete(t: SavedTrace) {
        viewModelScope.launch(Dispatchers.IO) {
            store.delete(t)
            refreshSaved()
        }
    }

    fun rename(t: SavedTrace, name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { store.rename(t, name) }
            refreshSaved()
        }
    }

    fun shareTraceFile(t: SavedTrace) {
        val ctx = getApplication<Application>()
        runCatching { Exporter.share(ctx, t.file, "application/octet-stream") }
            .onFailure { _messages.tryEmit("Partage impossible : ${it.message}") }
    }

    // ======================================================================
    // Export
    // ======================================================================

    /** Exporte en CSV la fenêtre visible (ou toute la mémoire si [whole]). */
    fun exportCsv(whole: Boolean, share: Boolean) {
        val (cap, start) = captureForSave() ?: return
        val s = s()
        val n = currentWindowSamples()
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val from = if (whole) 0 else max(0, floor(start).toInt())
                val to = if (whole) cap.length else min(cap.length, ceil(start + n).toInt())
                val offsets = FloatArray(cap.channelCount) { c ->
                    if (s.ch(c).coupling == Coupling.AC) Decimator.mean(cap.channels[c], 0, cap.length) else 0f
                }
                val trigRef = if (cap.triggerIndex >= 0) cap.triggerIndex else start
                val t0 = (from - trigRef) / cap.sampleRate
                val f = Exporter.writeCsv(
                    ctx, cap, from, to, offsets,
                    BooleanArray(cap.channelCount) { s.ch(it).enabled },
                    Array(cap.channelCount) { s.ch(it).unit }, t0,
                )
                deliver(f, "text/csv", share)
            } catch (e: Exception) {
                _messages.tryEmit("Export CSV impossible : ${e.message}")
            }
        }
    }

    /** Exporte une capture d'écran de l'oscillogramme en PNG. */
    fun exportPng(share: Boolean, density: Float) {
        val f = _frame.value ?: return
        val ctx = getApplication<Application>()
        val s = s()
        val cur = _cursors.value
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val bmp = ScopeRenderer.renderToBitmap(f, s, cur, 1920, 1080, density)
                val file = withContext(Dispatchers.IO) { Exporter.writePng(ctx, bmp) }
                deliver(file, "image/png", share)
            } catch (e: Exception) {
                _messages.tryEmit("Export PNG impossible : ${e.message}")
            }
        }
    }

    private suspend fun deliver(f: java.io.File, mime: String, share: Boolean) {
        val ctx = getApplication<Application>()
        if (share) withContext(Dispatchers.Main) { Exporter.share(ctx, f, mime) }
        else {
            val where = withContext(Dispatchers.IO) { Exporter.saveToPublic(ctx, f, mime) }
            _messages.tryEmit("Enregistré dans $where")
        }
    }

    fun unprocessedSupported() = engine.unprocessedSupported()

    companion object {
        private const val FRAME_MS = 33L
        private const val COLUMNS = 1200
        private const val XY_POINTS = 4096
        private const val AUTO_TIMEOUT_MS = 120L
        private const val ROLL_THRESHOLD_SEC = 1.0
        const val STATUS_WAIT = "Attente"
    }
}
