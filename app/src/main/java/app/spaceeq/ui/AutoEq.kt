package app.spaceeq.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.spaceeq.core.AutoEqEntry
import app.spaceeq.core.DeviceChoice
import app.spaceeq.core.AutoEqParser
import app.spaceeq.core.AutoEqProfile
import app.spaceeq.core.Engine
import app.spaceeq.core.FilterType
import app.spaceeq.core.ParamFilter
import kotlinx.coroutines.launch
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/** Searchable list of every AutoEq profile (cached on the phone after the first download). */
@Composable
fun AutoEqPicker(forDevice: DeviceChoice?, onDismiss: () -> Unit) {
    val a = LocalAccent.current
    val scope = rememberCoroutineScope()
    val repo = Engine.autoEqRepo
    var index by remember { mutableStateOf<List<AutoEqEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var reload by remember { mutableStateOf(0) }
    var pending by remember { mutableStateOf<AutoEqProfile?>(null) }
    val route by Engine.route.collectAsState()

    LaunchedEffect(reload) {
        loading = true; error = null
        repo.index(refresh = reload > 0).onSuccess { index = it }.onFailure { error = "Could not load the list (${it.message}). Connect to the internet once; it is saved for offline use afterwards." }
        loading = false
    }
    val results = remember(index, query) { index?.let { AutoEqParser.search(it, query) } ?: emptyList() }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box {
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(12.dp).clip(RoundedCornerShape(28.dp)).background(a.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("AutoEQ profile", color = a.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text("${forDevice?.let { "For ${it.name}" } ?: pending?.let { "Choose the headphones" } ?: "Pick a profile"}${index?.let { " · ${it.size} profiles" } ?: ""}", color = a.muted, fontSize = 13.sp)
                }
                TextButton({ reload++ }) { Text("Refresh", color = a.primary) }
                TextButton(onDismiss) { Text("Close", color = a.primary) }
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search headphones, e.g. HD 600") })
            busy?.let { Text("Loading $it…", color = a.primary, fontSize = 13.sp) }
            error?.let { Text(it, color = Accents.WARNING.primary, fontSize = 13.sp) }
            if (loading) Text("Loading the list…", color = a.muted, fontSize = 14.sp)
            if (pending != null) AssignChooser(pending!!, onDone = onDismiss, onBack = { pending = null }, modifier = Modifier.weight(1f)) else
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(results, key = { it.rawPath }) { e ->
                    Column(Modifier.fillMaxWidth().clickable(role = Role.Button) {
                        if (busy != null) return@clickable
                        busy = e.name
                        scope.launch {
                            repo.profile(e).onSuccess { p ->
                                busy = null
                                if (forDevice != null) { Engine.assignAutoEq(p, forDevice.key, forDevice.name); onDismiss() } else pending = p
                            }
                                .onFailure { busy = null; error = "Could not load ${e.name}: ${it.message}" }
                        }
                    }.padding(vertical = 8.dp, horizontal = 4.dp)) {
                        Text(e.label, color = a.text, fontSize = 16.sp)
                        Text(e.sub, color = a.muted, fontSize = 12.sp)
                    }
                }
            }
        }
        Box(Modifier.matchParentSize()) { FocusRing() }
        }
    }
}

private fun fcToSlider(f: Float) = ((log10(f.coerceIn(20f, 20000f)) - log10(20f)) / 3f)
private fun sliderToFc(v: Float): Float { val f = 20f * 10f.pow(v * 3f); return if (f < 1000f) (f / 1f).roundToInt().toFloat() else (f / 10f).roundToInt() * 10f }

/** Edits the imported filters: preamp, and per filter type, frequency, gain and Q. Edits are saved for this output. */
@Composable
fun AutoEqEditor(key: String, onDismiss: () -> Unit) {
    val a = LocalAccent.current
    val saved by Engine.autoEqSaved.collectAsState()
    val profile = saved[key]?.profile ?: run { onDismiss(); return }
    var open by remember { mutableStateOf(-1) }
    fun setFilter(i: Int, f: ParamFilter) = Engine.editAutoEq(key) { p -> p.withFilters(p.filters.toMutableList().also { it[i] = f }) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box {
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(12.dp).clip(RoundedCornerShape(28.dp)).background(a.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(profile.name, color = a.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text("${profile.source}${if (profile.edited) " · edited" else ""}", color = a.muted, fontSize = 13.sp)
                }
                TextButton({ Engine.editAutoEq(key) { p -> p.withFilters(p.filters + ParamFilter(FilterType.PK, 1000f, 0f, 1f)) }; open = profile.filters.size }) { Text("Add", color = a.primary) }
                TextButton(onDismiss) { Text("Done", color = a.primary) }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(a.surfaceHigh).padding(12.dp)) {
                        LabeledSlider("Preamp", profile.preampDb, Fmt.db1(profile.preampDb), { v -> Engine.editAutoEq(key) { p -> p.withFilters(p.filters, (v * 2).roundToInt() / 2f) } }, range = -20f..6f)
                    }
                }
                itemsIndexed(profile.filters) { i, f ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(a.surfaceHigh).padding(12.dp)) {
                        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = if (open == i) -1 else i }, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${f.type.label} · ${f.fc.roundToInt()} Hz", color = a.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Text("${Fmt.db1(f.gainDb)} · Q ${"%.2f".format(f.q)}", color = a.muted, fontSize = 12.sp)
                            }
                            FxSwitch(f.enabled, { setFilter(i, f.copy(enabled = it)) }, "Filter ${i + 1}")
                        }
                        if (open == i) {
                            Segmented(FilterType.entries.map { it.label }, f.type.ordinal, { setFilter(i, f.copy(type = FilterType.entries[it])) })
                            LabeledSlider("Frequency", fcToSlider(f.fc), "${f.fc.roundToInt()} Hz", { v -> setFilter(i, f.copy(fc = sliderToFc(v))) })
                            LabeledSlider("Gain", f.gainDb, Fmt.db1(f.gainDb), { v -> setFilter(i, f.copy(gainDb = (v * 10).roundToInt() / 10f)) }, range = -15f..15f)
                            LabeledSlider("Q", f.q, "%.2f".format(f.q), { v -> setFilter(i, f.copy(q = (v * 100).roundToInt() / 100f)) }, range = 0.2f..8f)
                            TextButton({ open = -1; Engine.editAutoEq(key) { p -> p.withFilters(p.filters.toMutableList().also { it.removeAt(i) }) } }) { Text("Remove filter", color = Accents.WARNING.primary) }
                        }
                    }
                }
            }
        }
        Box(Modifier.matchParentSize()) { FocusRing() }
        }
    }
}

/** Searchable list of community ViPER DDC files; the list ships with the app and each file is downloaded once when picked. */
@Composable
fun DdcPicker(onDismiss: () -> Unit) {
    val a = LocalAccent.current
    val scope = rememberCoroutineScope()
    val repo = Engine.ddcRepo
    var index by remember { mutableStateOf<List<app.spaceeq.core.DdcEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var reload by remember { mutableStateOf(0) }
    val route by Engine.route.collectAsState()
    LaunchedEffect(reload) {
        error = null
        repo.index(refresh = reload > 0).onSuccess { index = it }.onFailure { error = "Could not refresh the list (${it.message}); using the saved one." ; if (index == null) repo.index().onSuccess { l -> index = l } }
    }
    val results = remember(index, query) { index?.let { app.spaceeq.core.DdcIndex.search(it, query) } ?: emptyList() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box {
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(12.dp).clip(RoundedCornerShape(28.dp)).background(a.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("DDC library", color = a.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text("For ${route.name}${index?.let { " · ${it.size} files" } ?: ""}", color = a.muted, fontSize = 13.sp)
                }
                TextButton({ reload++ }) { Text("Refresh", color = a.primary) }
                TextButton(onDismiss) { Text("Close", color = a.primary) }
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search headphones, e.g. HD 650") })
            busy?.let { Text("Loading $it…", color = a.primary, fontSize = 13.sp) }
            error?.let { Text(it, color = Accents.WARNING.primary, fontSize = 13.sp) }
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(results, key = { it.repo + it.path }) { e ->
                    Column(Modifier.fillMaxWidth().clickable(role = Role.Button) {
                        if (busy != null) return@clickable
                        busy = e.name
                        scope.launch {
                            repo.load(e).onSuccess { Engine.setDdc(it); busy = null; onDismiss() }.onFailure { busy = null; error = "Could not load ${e.name}: ${it.message}" }
                        }
                    }.padding(vertical = 8.dp, horizontal = 4.dp)) {
                        Text(e.label, color = a.text, fontSize = 16.sp)
                        Text(e.sub, color = a.muted, fontSize = 12.sp)
                    }
                }
            }
        }
        Box(Modifier.matchParentSize()) { FocusRing() }
        }
    }
}

/** Second step of the picker: which headphones the profile is for (connected, saved, paired, or a typed name). */
@Composable
private fun AssignChooser(profile: AutoEqProfile, onDone: () -> Unit, onBack: () -> Unit, modifier: Modifier) {
    val a = LocalAccent.current
    var tick by remember { mutableStateOf(0) }
    var name by remember { mutableStateOf("") }
    val choices = remember(tick) { Engine.deviceChoices() }
    val perm = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { tick++ }
    LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            Text("Use ${profile.name} for", color = a.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text("It is only applied while those headphones are the output.", color = a.muted, fontSize = 12.sp)
        }
        items(choices, key = { it.key }) { c ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(a.surfaceHigh).clickable(role = Role.Button) { Engine.assignAutoEq(profile, c.key, c.name); onDone() }.padding(12.dp)) {
                Text(c.name, color = a.text, fontSize = 16.sp)
                Text(c.note, color = a.muted, fontSize = 12.sp)
            }
        }
        if (!Engine.hasBluetoothPermission()) item {
            TextButton({ perm.launch(android.Manifest.permission.BLUETOOTH_CONNECT) }) { Text("Show paired Bluetooth devices", color = a.primary) }
        }
        item {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Or type the headphone name") })
            Row {
                TextButton({ if (name.isNotBlank()) { val c = Engine.manualChoice(name); Engine.assignAutoEq(profile, c.key, c.name); onDone() } }) { Text("Assign to name", color = a.primary) }
                TextButton(onBack) { Text("Back to list", color = a.primary) }
            }
        }
    }
}
