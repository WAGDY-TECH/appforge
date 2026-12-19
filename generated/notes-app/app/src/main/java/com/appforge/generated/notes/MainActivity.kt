package com.appforge.generated.notes

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

private val Primary = Color(0xFF9A3412)
private val Secondary = Color(0xFF0F766E)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val dark = isSystemInDarkTheme()
            val scheme = if (dark) {
                darkColorScheme(primary = Primary, secondary = Secondary)
            } else {
                lightColorScheme(primary = Primary, secondary = Secondary)
            }
            MaterialTheme(colorScheme = scheme) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Surface(modifier = Modifier.fillMaxSize()) { AppScreen() }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScreen(vm: MainViewModel = viewModel()) {
    val items by vm.items.collectAsState(initial = emptyList())
    val query by vm.query.collectAsState()
    val editing = vm.editing
    Scaffold(
        topBar = { TopAppBar(title = { Text("ملاحظاتي") }) },
        floatingActionButton = {
            if (editing == null) {
                FloatingActionButton(
                    onClick = vm::startCreate,
                    modifier = Modifier.semantics { contentDescription = "ملاحظة جديدة" },
                ) { Text("+") }
            }
        },
    ) { padding ->
        if (editing != null) {
            EditorScreen(vm, editing.id != 0L, Modifier.padding(padding))
        } else {
            Column(Modifier.padding(padding).padding(16.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = vm::onQueryChange,
                    label = { Text("ابحث في ملاحظاتك") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (items.isEmpty()) {
                    Text(
                        "لا توجد عناصر بعد. اضغط + للإضافة.",
                        modifier = Modifier.padding(top = 24.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(items, key = { it.id }) { item ->
                        Card(
                            modifier = Modifier.fillMaxWidth()
                                .clickable { vm.startEdit(item) },
                        ) {
                            Column(Modifier.padding(16.dp)) {
                                Text(item.title, style = MaterialTheme.typography.titleMedium)
                        if (item.body.isNotBlank()) {
                            Text(item.body, style = MaterialTheme.typography.bodyMedium)
                        }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EditorScreen(vm: MainViewModel, isExisting: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("تحرير الملاحظة", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = vm.title,
            onValueChange = vm::onTitleChange,
            label = { Text("العنوان") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
            OutlinedTextField(
                value = vm.body,
                onValueChange = vm::onBodyChange,
                label = { Text("النص") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
            )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = vm::save) { Text("حفظ") }
            OutlinedButton(onClick = vm::cancelEdit) { Text("إلغاء") }
            if (isExisting) {
                TextButton(onClick = { vm.editing?.let(vm::delete) }) {
                    Text("حذف")
                }
            }
        }
    }
}
