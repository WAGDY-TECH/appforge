package com.appforge.ui.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.appforge.spec.AppSpec
import com.appforge.spec.SpecComponent
import com.appforge.ui.theme.parseHexColor

/**
 * Renders an AppSpec as the generated app would look: real screens and
 * components from the spec, navigable, with independent RTL/dark toggles.
 * Sample rows are clearly labelled as preview data.
 */
@Composable
fun SpecPreview(spec: AppSpec, modifier: Modifier = Modifier) {
    var currentScreenId by remember(spec) { mutableStateOf(spec.navigation.startScreen) }
    var rtl by remember(spec) { mutableStateOf(spec.app.direction == "rtl") }
    var dark by remember(spec) {
        mutableStateOf(spec.app.theme.darkMode == "dark")
    }
    val screen = spec.screens.firstOrNull { it.id == currentScreenId }
        ?: spec.screens.first()
    val primary = parseHexColor(spec.app.theme.primaryColor)
    val bg = if (dark) Color(0xFF121110) else Color(0xFFFFFBF5)
    val fg = if (dark) Color(0xFFF5F0E8) else Color(0xFF1C1917)

    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { rtl = !rtl }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (rtl) "RTL" else "LTR")
            }
            OutlinedButton(onClick = { dark = !dark }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (dark) "داكن" else "فاتح")
            }
            Spacer(Modifier.weight(1f))
            Text(spec.app.name, style = MaterialTheme.typography.titleMedium)
        }
        // Screen switcher (also reachable by tapping preview actions)
        Row(
            Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            spec.screens.forEach { s ->
                OutlinedButton(
                    onClick = { currentScreenId = s.id },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(s.title) }
            }
        }
        CompositionLocalProvider(
            LocalLayoutDirection provides
                if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
        ) {
            Surface(
                color = bg, contentColor = fg,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(screen.title, style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold)
                    screen.components.forEach { comp ->
                        PreviewComponent(comp, spec, primary, dark) { target ->
                            if (spec.screens.any { it.id == target }) {
                                currentScreenId = target
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewComponent(
    comp: SpecComponent,
    spec: AppSpec,
    primary: Color,
    dark: Boolean,
    onNavigate: (String) -> Unit,
) {
    when (comp.type) {
        "searchField" -> {
            var q by remember(comp.id) { mutableStateOf("") }
            OutlinedTextField(
                value = q, onValueChange = { q = it },
                label = { Text(comp.label) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                singleLine = true,
            )
        }
        "textField" -> {
            var v by remember(comp.id) { mutableStateOf("") }
            OutlinedTextField(
                value = v, onValueChange = { v = it },
                label = { Text(comp.label) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            )
        }
        "list" -> {
            Text(comp.label, style = MaterialTheme.typography.titleSmall)
            // Preview sample rows derived from the entity's searchable fields.
            val entity = spec.data.entities.firstOrNull()
            val titleField = entity?.fields?.firstOrNull { it.searchable }?.name ?: "title"
            listOf("عنصر تجريبي ١", "عنصر تجريبي ٢", "عنصر تجريبي ٣").forEach { row ->
                Card(
                    onClick = { comp.action?.target?.let(onNavigate) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(row, fontWeight = FontWeight.SemiBold)
                        Text("معاينة · حقل: $titleField",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        "fab" -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomEnd) {
            Button(
                onClick = { comp.action?.target?.let(onNavigate) },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("+ ${comp.label}") }
        }
        "button" -> Button(
            onClick = {
                when (comp.action?.type) {
                    "navigate", "create" -> comp.action?.target?.let(onNavigate)
                    "back" -> onNavigate(spec.navigation.startScreen)
                    else -> Unit // save/delete are inert in preview
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(comp.label) }
        "text" -> Text(comp.label, style = MaterialTheme.typography.bodyLarge)
        else -> Text(comp.label)
    }
    Spacer(Modifier.height(0.dp))
    Box(Modifier.background(primary.copy(alpha = 0f)))
}
