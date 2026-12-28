package app.spaceeq.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spaceeq.core.Engine

/** An effect that is on keeps the user's choice (open at first); one that is off starts closed, and opening it is not kept. */
fun cardExpanded(on: Boolean, saved: Boolean?, peeked: Boolean): Boolean = if (on) saved ?: true else peeked

/**
 * A collapsible card for one effect: title, a line saying what it is set to, and its switch.
 * [id] keys the saved open state. Pass null for [onToggle] when there is nothing to switch.
 * [available] false shows only the header, dimmed, for an effect that cannot run here.
 * [keepOpen] keeps an open card open when it is switched off, for one that has switches inside.
 */
@Composable
fun EffectCard(
    id: String, title: String, summary: String, on: Boolean, onToggle: ((Boolean) -> Unit)?,
    dimmed: Boolean = !on, available: Boolean = true, idle: Boolean = false, keepOpen: Boolean = false, content: @Composable () -> Unit,
) {
    val a = LocalAccent.current
    val ui by Engine.ui.collectAsState()
    var peeked by rememberSaveable(id, on && !keepOpen, keepOpen) { mutableStateOf(false) }
    // an effect set to nothing starts closed like one that is off; one already open stays open while it is dragged there
    val active = on && !idle
    val expanded = available && cardExpanded(active, ui.cards[id], peeked)
    LaunchedEffect(expanded, idle) { if (expanded && !idle) peeked = true }
    Card(Modifier.alpha(if (dimmed || !available) .6f else 1f)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp)
                    .clickable(enabled = available, role = Role.Button, onClickLabel = if (expanded) "Close $title" else "Open $title") {
                        if (!expanded) peeked = true else peeked = false
                        if (active) Engine.setUi { it.copy(cards = it.cards + (id to !expanded)) }
                    }.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f).padding(vertical = 2.dp)) {
                    H2(title)
                    Text(summary, color = a.muted, fontSize = 13.sp, lineHeight = 17.sp)
                }
                if (available) SvgIcon(if (expanded) "M7 14l5-5 5 5" else "M7 10l5 5 5-5", a.muted, size = 20.dp)
            }
            if (onToggle != null && available) FxSwitch(on, onToggle, title)
        }
        AnimatedVisibility(expanded) { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { content() } }
    }
}
