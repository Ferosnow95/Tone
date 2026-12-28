package app.spaceeq.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One choice of a [SelectField]. Items with the same [group] must be next to each other; [deletable] adds a Delete button. */
data class SelectItem(val key: String, val label: String, val group: String? = null, val sub: String? = null, val deletable: Boolean = false)

object SelectRules {
    const val MENU_MAX = 8
    private const val SEARCH_FROM = 6

    /** Long, grouped or editable lists open a sheet; short plain ones a menu at the field. */
    fun usesSheet(items: List<SelectItem>, action: Boolean): Boolean = action || items.size > MENU_MAX || items.any { it.group != null || it.deletable }
    fun searchable(items: List<SelectItem>): Boolean = items.size >= SEARCH_FROM

    /** Matches the label or the group name, ignoring case. */
    fun filter(items: List<SelectItem>, query: String): List<SelectItem> {
        val q = query.trim()
        return if (q.isEmpty()) items else items.filter { it.label.contains(q, true) || it.group?.contains(q, true) == true }
    }
}

private const val CHEVRON = "M7 10l5 5 5-5"
private const val TICK = "M5 12.5l4.5 4.5L19 7.5"

/** A labelled field showing the current value; opens a dropdown menu or a bottom sheet with the choices. */
@Composable
fun SelectField(
    label: String, items: List<SelectItem>, selected: String?, onSelect: (String) -> Unit, modifier: Modifier = Modifier,
    placeholder: String = "None", actionLabel: String? = null, onAction: () -> Unit = {}, onDelete: (String) -> Unit = {},
) {
    val a = LocalAccent.current
    var open by remember { mutableStateOf(false) }
    val value = items.firstOrNull { it.key == selected }?.label ?: placeholder
    val sheet = SelectRules.usesSheet(items, actionLabel != null)
    Box(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, a.outline, RoundedCornerShape(16.dp))
                .clickable(role = Role.DropdownList) { open = true }.semantics { contentDescription = "$label: $value" }.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, color = a.muted, fontSize = 12.sp)
                Text(value, color = a.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SvgIcon(CHEVRON, a.muted, size = 20.dp)
        }
        if (!sheet) DropdownMenu(open, { open = false }, containerColor = a.surfaceHigh) {
            items.forEach { item ->
                DropdownMenuItem(
                    modifier = Modifier.focusBorder().semantics { this.selected = item.key == selected },
                    text = { Text(item.label, color = a.text) },
                    trailingIcon = if (item.key == selected) ({ SvgIcon(TICK, a.primary, size = 18.dp) }) else null,
                    onClick = { open = false; onSelect(item.key) },
                )
            }
        }
    }
    if (sheet && open) SelectSheet(label, items, selected, { open = false; onSelect(it) }, { open = false }, actionLabel, { open = false; onAction() }, onDelete)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectSheet(
    title: String, items: List<SelectItem>, selected: String?, onSelect: (String) -> Unit, onClose: () -> Unit,
    actionLabel: String?, onAction: () -> Unit, onDelete: (String) -> Unit,
) {
    val a = LocalAccent.current
    var query by remember { mutableStateOf("") }
    val shown = SelectRules.filter(items, query)
    // a low window keeps the title and the search box, and the list gives way
    val height = (LocalConfiguration.current.screenHeightDp - 190).coerceIn(140, 480).dp
    val current = remember { FocusRequester() }
    val pad = padInUse()
    val start = remember { val i = items.indexOfFirst { it.key == selected }; if (i < 3) 0 else i + items.take(i + 1).mapNotNull { it.group }.distinct().size - 1 }
    val list = rememberLazyListState(start)
    ModalBottomSheet(onDismissRequest = onClose, containerColor = a.surface, dragHandle = null, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LaunchedEffect(pad) { if (pad) runCatching { current.requestFocus() } }
        Box {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = a.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (actionLabel != null) TextButton(onAction, Modifier.focusBorder()) { Text(actionLabel, color = a.primary) }
                    TextButton(onClose, Modifier.focusBorder()) { Text("Close", color = a.primary) }
                }
                if (SelectRules.searchable(items)) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search") })
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = height), state = list) {
                    var group: String? = null
                    shown.forEach { item ->
                        if (item.group != null && item.group != group) {
                            group = item.group
                            val name = item.group
                            item(key = "group:$name") { Text(name, color = a.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 2.dp)) }
                        }
                        items(listOf(item), key = { it.key }) {
                            val on = it.key == selected
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Row(
                                    Modifier.weight(1f).then(if (on || (selected == null && it == shown.first())) Modifier.focusRequester(current) else Modifier)
                                        .heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(if (on) a.container else androidx.compose.ui.graphics.Color.Transparent)
                                        .clickable(role = Role.RadioButton) { onSelect(it.key) }.semantics { this.selected = on }.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(it.label, color = a.text, fontSize = 15.sp)
                                        if (it.sub != null) Text(it.sub, color = a.muted, fontSize = 12.sp)
                                    }
                                    if (on) SvgIcon(TICK, a.primary, size = 20.dp)
                                }
                                if (it.deletable) TextButton({ onDelete(it.key) }, Modifier.focusBorder().semantics { contentDescription = "Delete ${it.label}" }) { Text("Delete", color = Accents.WARNING.primary) }
                            }
                        }
                    }
                }
                if (shown.isEmpty()) Text("Nothing matches", color = a.muted, fontSize = 14.sp, modifier = Modifier.padding(12.dp))
            }
            Box(Modifier.matchParentSize()) { FocusRing() }
        }
    }
}
