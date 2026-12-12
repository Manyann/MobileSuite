package com.oscillopro.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oscillopro.app.data.ScopeSettings

@Composable
fun MainScreen(vm: ScopeViewModel, hasPermission: Boolean, onRequestPermission: () -> Unit) {
    val settings by vm.settings.collectAsState()
    val frame by vm.frame.collectAsState()
    val cursors by vm.cursors.collectAsState()
    val runState by vm.runState.collectAsState()
    val recalled by vm.recalledName.collectAsState()
    var activeChannel by rememberSaveable { mutableIntStateOf(0) }
    var saveDialog by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val density = LocalDensity.current.density

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        if (!hasPermission) {
            Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Oscillo Pro a besoin du micro pour acquérir le signal.", textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Button(onClick = onRequestPermission, modifier = Modifier.padding(top = 12.dp)) { Text("Autoriser le micro") }
            }
            return@Box
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val landscape = maxWidth > maxHeight
            Column(Modifier.fillMaxSize()) {
                TopBar(
                    runState = runState,
                    status = frame?.status ?: "—",
                    recalled = recalled,
                    onRun = vm::toggleRun,
                    onSingle = vm::single,
                    onAutoset = vm::autoset,
                    onSave = { saveDialog = true },
                    onScreenshot = { vm.exportPng(share = false, density = density) },
                )
                if (landscape) {
                    Row(Modifier.fillMaxSize()) {
                        ScopeDisplay(vm, frame, settings, cursors, activeChannel,
                            Modifier.weight(1f).fillMaxHeight().padding(4.dp))
                        ControlPanel(vm, activeChannel, { activeChannel = it }, Modifier.width(320.dp).fillMaxHeight())
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        ScopeDisplay(vm, frame, settings, cursors, activeChannel,
                            Modifier.fillMaxWidth().aspectRatio(ScopeSettings.H_DIVS / ScopeSettings.V_DIVS.toFloat()).padding(4.dp))
                        ControlPanel(vm, activeChannel, { activeChannel = it }, Modifier.fillMaxWidth().weight(1f))
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    if (saveDialog) {
        NameDialog("Enregistrer le signal", vm.defaultTraceName(), onDismiss = { saveDialog = false }) {
            vm.saveCurrent(it); saveDialog = false
        }
    }
}

@Composable
private fun TopBar(
    runState: RunState,
    status: String,
    recalled: String?,
    onRun: () -> Unit,
    onSingle: () -> Unit,
    onAutoset: () -> Unit,
    onSave: () -> Unit,
    onScreenshot: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val running = runState == RunState.RUNNING
        Button(
            onClick = onRun,
            colors = ButtonDefaults.buttonColors(containerColor = if (running) Color(0xFF1E8E3E) else Color(0xFFC62828), contentColor = Color.White),
            contentPadding = PaddingValues(horizontal = 14.dp),
            shape = RoundedCornerShape(8.dp),
        ) { Text(if (running) "RUN" else "STOP", fontWeight = FontWeight.Bold) }
        OutlinedButton(
            onClick = onSingle, contentPadding = PaddingValues(horizontal = 10.dp), shape = RoundedCornerShape(8.dp),
            colors = if (runState == RunState.WAITING_SINGLE) ButtonDefaults.outlinedButtonColors(containerColor = Color(0xFF5D4037)) else ButtonDefaults.outlinedButtonColors(),
        ) { Text("SINGLE", fontSize = 12.sp) }
        IconButton(onClick = onAutoset) { Icon(Icons.Default.AutoFixHigh, "Autoset") }
        Text(
            if (recalled != null) "Rappel : $recalled" else status,
            Modifier.weight(1f), fontFamily = FontFamily.Monospace, fontSize = 13.sp, maxLines = 1,
            color = when (status) {
                "Trig'd" -> Color(0xFF7CFF9B)
                ScopeViewModel.STATUS_WAIT -> Color(0xFFFFC107)
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        IconButton(onClick = onSave) { Icon(Icons.Default.Save, "Enregistrer") }
        IconButton(onClick = onScreenshot) { Icon(Icons.Default.PhotoCamera, "Capture d'écran") }
    }
}
