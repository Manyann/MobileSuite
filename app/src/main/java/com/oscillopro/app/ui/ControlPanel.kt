package com.oscillopro.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oscillopro.app.audio.AudioEngine
import com.oscillopro.app.audio.InputSource
import com.oscillopro.app.data.Coupling
import com.oscillopro.app.data.CursorMode
import com.oscillopro.app.data.DisplayMode
import com.oscillopro.app.data.Format
import com.oscillopro.app.data.MathOp
import com.oscillopro.app.data.SavedTrace
import com.oscillopro.app.data.ScopeSettings
import com.oscillopro.app.dsp.TriggerMode
import com.oscillopro.app.dsp.TriggerSlope
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val TABS = listOf("Voies", "Horizontal", "Trigger", "Mesures", "Curseurs", "Mémoire", "Entrée")

@Composable
fun ControlPanel(
    vm: ScopeViewModel,
    activeChannel: Int,
    onActiveChannel: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val s by vm.settings.collectAsState()
    val frame by vm.frame.collectAsState()
    Column(modifier) {
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 4.dp) {
            TABS.forEachIndexed { i, t ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t, fontSize = 13.sp) })
            }
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp)
        ) {
            when (tab) {
                0 -> ChannelsTab(vm, s, activeChannel, onActiveChannel)
                1 -> HorizontalTab(vm, s, frame)
                2 -> TriggerTab(vm, s, frame)
                3 -> MeasurementsTab(vm, s, frame)
                4 -> CursorsTab(vm, s, frame)
                5 -> MemoryTab(vm)
                6 -> InputTab(vm, s)
            }
        }
    }
}

// ---------------------------------------------------------------------------
@Composable
private fun ChannelsTab(vm: ScopeViewModel, s: ScopeSettings, active: Int, onActive: (Int) -> Unit) {
    ChipsRow("Voie active (gestes)", listOf(0, 1), active, { "CH${it + 1}" }, onActive)
    for (c in 0..1) {
        val ch = s.ch(c)
        Divider()
        SectionTitle("CH${c + 1}", ScopeColors.ch[c])
        SwitchRow("Affichée", ch.enabled) { en -> vm.updateSettings { it.withChannel(c) { x -> x.copy(enabled = en) } } }
        StepperRow("Volts / div", Format.volt(ch.voltsPerDiv, ch.unit), { vm.stepVolts(c, -1) }, { vm.stepVolts(c, +1) }, ScopeColors.ch[c])
        SliderRow("Position", ch.offsetDiv, -4f..4f, "%.2f div".format(ch.offsetDiv)) { vm.setOffset(c, it) }
        ChipsRow("Couplage", Coupling.values().toList(), ch.coupling, { it.name }) { v ->
            vm.updateSettings { it.withChannel(c) { x -> x.copy(coupling = v) } }
        }
        ChipsRow("Sonde", listOf(1, 10), ch.probe, { "×$it" }) { v ->
            vm.updateSettings { it.withChannel(c) { x -> x.copy(probe = v) } }
        }
        SwitchRow("Inverser", ch.invert) { v -> vm.updateSettings { it.withChannel(c) { x -> x.copy(invert = v) } } }
    }
    Divider()
    SectionTitle("Affichage")
    ChipsRow("Mode", DisplayMode.values().toList(), s.displayMode, { if (it == DisplayMode.YT) "Y(t)" else "XY (Lissajous)" }) { v ->
        vm.updateSettings { it.copy(displayMode = v, channels = if (v == DisplayMode.XY) it.channels.map { c -> c.copy(enabled = true) } else it.channels) }
    }
    if (s.displayMode == DisplayMode.XY) {
        SwitchRow("Rémanence douce", s.xyPersistence) { v -> vm.updateSettings { it.copy(xyPersistence = v) } }
    }
    ChipsRow("Voie mathématique", MathOp.values().toList(), s.math, { it.label }) { v -> vm.updateSettings { it.copy(math = v) } }
    SliderRow("Épaisseur du tracé", s.lineWidthDp, 0.5f..4f, "%.1f dp".format(s.lineWidthDp)) { v -> vm.updateSettings { it.copy(lineWidthDp = v) } }
}

// ---------------------------------------------------------------------------
@Composable
private fun HorizontalTab(vm: ScopeViewModel, s: ScopeSettings, frame: DisplayFrame?) {
    SectionTitle("Base de temps")
    StepperRow("Temps / div", Format.time(s.timePerDiv), { vm.stepTimebase(-1) }, { vm.stepTimebase(+1) })
    KeyValue("Fenêtre affichée", Format.time(s.timePerDiv * ScopeSettings.H_DIVS))
    frame?.let { KeyValue("Échantillonnage", "${it.sampleRate} Hz") }
    ChipsRow("Position du déclenchement", listOf(0.1f, 0.25f, 0.5f, 0.75f, 0.9f), s.trigger.position, { "${(it * 100).toInt()} %" }) { v ->
        vm.updateSettings { it.copy(trigger = it.trigger.copy(position = v)) }
    }
    Divider()
    SectionTitle("Mémoire d'acquisition")
    ChipsRow("Profondeur", listOf(1f, 5f, 10f, 30f, 60f), s.bufferSeconds, { "${it.toInt()} s" }) { v ->
        vm.updateSettings { it.copy(bufferSeconds = v) }
    }
    Text(
        "À l'arrêt (tap sur l'écran ou STOP), faites glisser horizontalement pour naviguer dans toute la mémoire et pincez pour zoomer. " +
            "Au-delà de 100 ms/div en mode AUTO, l'affichage passe en défilement (Roll).",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Divider()
    SectionTitle("Fréquence d'échantillonnage")
    ChipsRow(null, AudioEngine.SAMPLE_RATES, s.sampleRate, { if (it >= 1000) "${it / 1000.0} k".replace(".0 k", " k") else "$it" }) { v ->
        vm.updateSettings { it.copy(sampleRate = v) }
    }
    Text("Si la fréquence n'est pas supportée par le matériel, Android la convertit ou l'ouverture échoue.", fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ---------------------------------------------------------------------------
@Composable
private fun TriggerTab(vm: ScopeViewModel, s: ScopeSettings, frame: DisplayFrame?) {
    val t = s.trigger
    SectionTitle("Déclenchement", ScopeColors.trigger)
    ChipsRow("Mode", TriggerMode.values().toList(), t.mode, {
        when (it) { TriggerMode.AUTO -> "Auto"; TriggerMode.NORMAL -> "Normal"; TriggerMode.SINGLE -> "Impulsion (single)" }
    }) { v -> vm.updateSettings { it.copy(trigger = it.trigger.copy(mode = v)) } }
    ChipsRow("Front", TriggerSlope.values().toList(), t.slope, {
        when (it) { TriggerSlope.RISING -> "Montant ↑"; TriggerSlope.FALLING -> "Descendant ↓"; TriggerSlope.BOTH -> "Les deux ↕" }
    }) { v -> vm.updateSettings { it.copy(trigger = it.trigger.copy(slope = v)) } }
    ChipsRow("Source", listOf(0, 1), t.source, { "CH${it + 1}" }) { v -> vm.updateSettings { it.copy(trigger = it.trigger.copy(source = v)) } }
    val src = s.ch(t.source.coerceIn(0, 1))
    val range = src.voltsPerDiv * 4f
    SliderRow("Niveau", t.level, -range..range, Format.volt(t.level, src.unit)) { vm.setTriggerLevel(it) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.setTriggerLevel(0f) }) { Text("Zéro") }
        OutlinedButton(onClick = {
            val m = frame?.measurements?.getOrNull(t.source)
            if (m != null && !m.vMax.isNaN()) vm.setTriggerLevel((m.vMax + m.vMin) / 2f)
        }) { Text("50 %") }
    }
    SliderRow("Hystérésis (anti-bruit)", t.hysteresis, 0f..1f, "%.2f div".format(t.hysteresis)) { v ->
        vm.updateSettings { it.copy(trigger = it.trigger.copy(hysteresis = v)) }
    }
    ChipsRow("Holdoff", listOf(0f, 0.001f, 0.01f, 0.05f, 0.1f, 0.5f), t.holdoff, { if (it == 0f) "Off" else Format.time(it.toDouble()) }) { v ->
        vm.updateSettings { it.copy(trigger = it.trigger.copy(holdoff = v)) }
    }
    Text(
        "Auto : affiche même sans déclenchement. Normal : n'affiche que les déclenchements. " +
            "Impulsion : se fige sur le premier événement (bouton SINGLE pour réarmer). Glissez le repère T à droite de l'écran pour régler le niveau.",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// ---------------------------------------------------------------------------
@Composable
private fun MeasurementsTab(vm: ScopeViewModel, s: ScopeSettings, frame: DisplayFrame?) {
    SwitchRow("Afficher les mesures sur l'écran", s.showMeasurements) { v -> vm.updateSettings { it.copy(showMeasurements = v) } }
    if (frame == null) return
    for (c in 0..1) {
        val ch = s.ch(c)
        if (!ch.enabled) continue
        val m = frame.measurements[c]
        val col = ScopeColors.ch[c]
        Divider()
        SectionTitle("CH${c + 1}", col)
        KeyValue("Fréquence", Format.freq(m.frequency), col)
        KeyValue("Fréquence moyenne", Format.freq(frame.avgFrequency[c]), col)
        KeyValue("Période", Format.time(m.period), col)
        KeyValue("Crête-à-crête (Vpp)", Format.volt(m.vpp, ch.unit), col)
        KeyValue("Max / Min", "${Format.volt(m.vMax, ch.unit)} / ${Format.volt(m.vMin, ch.unit)}", col)
        KeyValue("Moyenne", Format.volt(m.vMean, ch.unit), col)
        KeyValue("RMS", Format.volt(m.vRms, ch.unit), col)
        KeyValue("RMS (AC)", Format.volt(m.vRmsAc, ch.unit), col)
        KeyValue("Rapport cyclique", Format.percent(m.dutyCycle), col)
        KeyValue("Temps de montée 10-90 %", Format.time(m.riseTime), col)
        KeyValue("Temps de descente 90-10 %", Format.time(m.fallTime), col)
    }
    if (!frame.phaseDeg.isNaN()) {
        Divider()
        KeyValue("Déphasage CH1 → CH2", Format.degrees(frame.phaseDeg))
    }
    Text("Amplitudes mesurées sur la fenêtre visible ; fréquence et temps sur au moins 100 ms de signal.",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
}

// ---------------------------------------------------------------------------
@Composable
private fun CursorsTab(vm: ScopeViewModel, s: ScopeSettings, frame: DisplayFrame?) {
    val cur by vm.cursors.collectAsState()
    SectionTitle("Curseurs de mesure", ScopeColors.cursor)
    ChipsRow("Type", CursorMode.values().toList(), s.cursorMode, { it.label }) { v -> vm.updateSettings { it.copy(cursorMode = v) } }
    ChipsRow("Voie des curseurs de tension", listOf(0, 1), s.cursorChannel, { "CH${it + 1}" }) { v ->
        vm.updateSettings { it.copy(cursorChannel = v) }
    }
    OutlinedButton(onClick = { vm.setCursors(Cursors()) }) { Text("Recentrer les curseurs") }
    if (frame != null && s.cursorMode != CursorMode.OFF) {
        Divider()
        ScopeRenderer.cursorReadout(frame, s, cur).forEach {
            Text(it, color = ScopeColors.cursor, fontSize = 13.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        }
    }
    Text("Faites glisser les lignes pointillées directement sur l'écran.", fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
}

// ---------------------------------------------------------------------------
@Composable
private fun MemoryTab(vm: ScopeViewModel) {
    val saved by vm.saved.collectAsState()
    val ref by vm.reference.collectAsState()
    val recalled by vm.recalledName.collectAsState()
    val density = LocalDensity.current.density
    var saveDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<SavedTrace?>(null) }
    var deleteTarget by remember { mutableStateOf<SavedTrace?>(null) }

    SectionTitle("Enregistrer")
    Button(onClick = { saveDialog = true }, modifier = Modifier.fillMaxWidth()) { Text("Enregistrer le signal") }
    if (recalled != null) {
        Text("Affiché : $recalled", fontSize = 12.sp, color = MaterialTheme.colorScheme.tertiary)
        OutlinedButton(onClick = { vm.run() }) { Text("Revenir au direct") }
    }

    Divider()
    SectionTitle("Exporter")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.exportCsv(whole = false, share = false) }, Modifier.weight(1f)) { Text("CSV fenêtre", fontSize = 12.sp) }
        OutlinedButton(onClick = { vm.exportCsv(whole = true, share = false) }, Modifier.weight(1f)) { Text("CSV mémoire", fontSize = 12.sp) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.exportPng(share = false, density = density) }, Modifier.weight(1f)) { Text("Image PNG", fontSize = 12.sp) }
        OutlinedButton(onClick = { vm.exportCsv(whole = false, share = true) }, Modifier.weight(1f)) { Text("Partager CSV", fontSize = 12.sp) }
    }
    OutlinedButton(onClick = { vm.exportPng(share = true, density = density) }, Modifier.fillMaxWidth()) { Text("Partager l'image", fontSize = 12.sp) }

    Divider()
    SectionTitle("Signaux enregistrés (${saved.size})")
    if (ref != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Référence affichée en gris", Modifier.weight(1f), fontSize = 12.sp, color = ScopeColors.reference)
            TextButton(onClick = { vm.setAsReference(null) }) { Text("Retirer") }
        }
    }
    if (saved.isEmpty()) Text("Aucun signal enregistré.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val df = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE) }
    saved.forEach { t ->
        Card(
            Modifier.fillMaxWidth().padding(vertical = 3.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(Modifier.padding(8.dp)) {
                Text(t.name, fontSize = 13.sp, color = Color.White)
                Text("${df.format(Date(t.timestamp))} · ${Format.time(t.durationSec)} · ${t.sampleRate} Hz",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { vm.recall(t) }) { Text("Rappeler", fontSize = 12.sp) }
                    TextButton(onClick = { vm.setAsReference(t) }) { Text("Référence", fontSize = 12.sp) }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                        IconButton(onClick = { renameTarget = t }) { Icon(Icons.Default.Edit, "Renommer") }
                        IconButton(onClick = { vm.shareTraceFile(t) }) { Icon(Icons.Default.Share, "Partager") }
                        IconButton(onClick = { deleteTarget = t }) { Icon(Icons.Default.Delete, "Supprimer") }
                    }
                }
            }
        }
    }

    if (saveDialog) {
        NameDialog("Enregistrer le signal", vm.defaultTraceName(), onDismiss = { saveDialog = false }) {
            vm.saveCurrent(it); saveDialog = false
        }
    }
    renameTarget?.let { t ->
        NameDialog("Renommer", t.name, onDismiss = { renameTarget = null }) { vm.rename(t, it); renameTarget = null }
    }
    deleteTarget?.let { t ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Supprimer ?") },
            text = { Text(t.name) },
            confirmButton = { TextButton(onClick = { vm.delete(t); deleteTarget = null }) { Text("Supprimer") } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Annuler") } },
        )
    }
}

@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Nom") }) },
        confirmButton = { TextButton(onClick = { onConfirm(name) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

// ---------------------------------------------------------------------------
@Composable
private fun InputTab(vm: ScopeViewModel, s: ScopeSettings) {
    val inputs by vm.inputs.collectAsState()
    val status by vm.engineStatus.collectAsState()
    SectionTitle("Entrée audio")
    KeyValue("État", if (status.running) "Acquisition" else "Arrêtée")
    KeyValue("Périphérique", status.deviceName.ifBlank { "—" })
    KeyValue("Voies", if (status.channels == 2) "Stéréo (2)" else if (status.channels == 1) "Mono (CH2 = CH1)" else "—")
    KeyValue("Fréquence réelle", if (status.sampleRate > 0) "${status.sampleRate} Hz" else "—")
    status.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }

    ChipsRow("Périphérique d'entrée", listOf<Int?>(null) + inputs.map { it.id }, s.deviceId, { id ->
        if (id == null) "Par défaut" else inputs.firstOrNull { it.id == id }?.name ?: "#$id"
    }) { v -> vm.updateSettings { it.copy(deviceId = v) } }
    SwitchRow("Stéréo (2 voies)", s.stereo) { v -> vm.updateSettings { it.copy(stereo = v) } }
    val unp = remember { vm.unprocessedSupported() }
    ChipsRow("Source Android", InputSource.values().toList(), s.source, {
        if (it == InputSource.UNPROCESSED && !unp) it.label + " (non supporté)" else it.label
    }) { v -> vm.updateSettings { it.copy(source = v) } }
    Text(
        "« Brut » désactive le contrôle automatique de gain et les filtres quand le téléphone le permet : indispensable pour des mesures fiables. " +
            "Pour 2 vraies voies, utilisez une interface audio USB stéréo (adaptateur USB-C).",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Divider()
    SectionTitle("Calibration")
    Text("Injectez un signal d'amplitude connue (ex. 1 V crête-à-crête), saisissez sa valeur puis touchez Calibrer.",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    for (c in 0..1) CalibrationRow(vm, s, c)

    Divider()
    Text(
        "⚠ L'entrée micro supporte environ 1 V maximum. Pour mesurer un circuit, utilisez un diviseur de tension et des diodes de protection. " +
            "Ne branchez jamais le téléphone sur le secteur ou une tension dangereuse.",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.error,
    )
}

@Composable
private fun CalibrationRow(vm: ScopeViewModel, s: ScopeSettings, c: Int) {
    var text by remember { mutableStateOf("1.0") }
    val ch = s.ch(c)
    Column(Modifier.padding(vertical = 4.dp)) {
        Text("CH${c + 1} : " + if (ch.calibrated) "calibré (×${"%.4g".format(ch.calibration)})" else "non calibré (unités relatives « u »)",
            color = ScopeColors.ch[c], fontSize = 13.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, singleLine = true, label = { Text("Vpp connu") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
            )
            Button(onClick = { text.replace(',', '.').toFloatOrNull()?.let { vm.calibrate(c, it) } }) { Text("Calibrer") }
            if (ch.calibrated) TextButton(onClick = { vm.resetCalibration(c) }) { Text("RAZ") }
        }
    }
}
