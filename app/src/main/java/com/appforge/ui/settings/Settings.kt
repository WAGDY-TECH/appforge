package com.appforge.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.appforge.domain.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
) : ViewModel() {
    val themeMode: StateFlow<String> = settings.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "system")
    val language: StateFlow<String> = settings.language
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "ar")
    val backendBaseUrl: StateFlow<String> = settings.backendBaseUrl
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    fun setTheme(value: String) = viewModelScope.launch { settings.setThemeMode(value) }
    fun setLanguage(value: String) = viewModelScope.launch { settings.setLanguage(value) }
    fun setBackendUrl(value: String) =
        viewModelScope.launch { settings.setBackendBaseUrl(value) }
}

@Composable
fun SettingsScreen(vm: SettingsViewModel = hiltViewModel()) {
    val theme by vm.themeMode.collectAsState()
    val language by vm.language.collectAsState()
    val savedUrl by vm.backendBaseUrl.collectAsState()
    var urlDraft by remember(savedUrl) { mutableStateOf(savedUrl) }
    var saved by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("الإعدادات", style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold)

        Text("المظهر", style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to "حسب النظام", "light" to "فاتح", "dark" to "داكن")
                .forEach { (value, label) ->
                    OutlinedButton(onClick = { vm.setTheme(value) },
                        modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(if (theme == value) "● $label" else label)
                    }
                }
        }

        Text("اللغة والاتجاه", style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("ar" to "العربية (RTL)", "en" to "English (LTR)").forEach { (value, label) ->
                OutlinedButton(onClick = { vm.setLanguage(value) },
                    modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (language == value) "● $label" else label)
                }
            }
        }
        Text("تغيّر اللغة اتجاه الواجهة فورًا؛ نصوص الواجهة عربية في هذه النسخة.",
            style = MaterialTheme.typography.bodySmall)

        Text("الخادم الوسيط", style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold)
        Text(
            "عنوان خادم AppForge الوسيط الذي يولّد المواصفات ويطلق البناء السحابي. " +
                "اتركه فارغًا إن لم يوجد خادم بعد؛ القوالب والمحرر والمعاينة تعمل محليًا. " +
                "لا تُدخل أي مفتاح API هنا أبدًا — المفاتيح على الخادم فقط.",
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
            value = urlDraft,
            onValueChange = { urlDraft = it; saved = false },
            label = { Text("https://example.com/") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            singleLine = true,
        )
        Button(
            onClick = { vm.setBackendUrl(urlDraft); saved = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("حفظ عنوان الخادم") }
        if (saved) Text("حُفظ ✓", color = MaterialTheme.colorScheme.secondary)

        Text("حول", style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold)
        Text("AppForge 1.0 — يحوّل وصفك إلى مواصفة منظمة ثم تطبيق Android " +
            "يُبنى في السحابة ويُسلّم APK موقّعًا. مشاريعك محفوظة على جهازك.")
    }
}
