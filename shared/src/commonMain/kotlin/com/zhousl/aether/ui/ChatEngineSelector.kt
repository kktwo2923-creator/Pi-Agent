package com.zhousl.aether.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zhousl.aether.data.ChatEngine
import com.zhousl.aether.ui.theme.AetherOnSurface
import com.zhousl.aether.ui.theme.AetherOnSurfaceVariant
import com.zhousl.aether.ui.theme.AetherSurface
import com.zhousl.aether.ui.theme.AetherSurfaceHigh

/** Changes only the next turn's engine, never the selected model, draft or conversation. */
@Composable
fun ChatEngineSelector(selected: ChatEngine, enabled: Boolean, onSelect: (ChatEngine) -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            Modifier.selectableGroup().background(AetherSurfaceHigh, CircleShape).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChatEngine.entries.forEach { engine ->
                val active = selected == engine
                Box(
                    Modifier.widthIn(min = 80.dp).heightIn(min = 48.dp).clip(CircleShape)
                        .testTag("chat-engine-${engine.name}")
                        .selectable(active, enabled = enabled, role = Role.RadioButton) {
                            if (!active) onSelect(engine)
                        }.padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = engine.name,
                        modifier = Modifier.then(if (active) Modifier.background(AetherSurface, CircleShape) else Modifier)
                            .widthIn(min = 80.dp).padding(horizontal = 16.dp, vertical = 9.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        color = if (active) AetherOnSurface else AetherOnSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}
