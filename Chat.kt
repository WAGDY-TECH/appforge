package com.appforge.ui.chat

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
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.appforge.domain.BackendResult
import com.appforge.domain.ProjectRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class ChatUiState(
    val description: String = "",
    val busy: Boolean = false,
    val status: String? = null,
    val error: String? = null,
)

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val repo: ProjectRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state

    fun onDescriptionChange(value: String) {
        _state.value = _state.value.copy(description = value, error = null)
    }

    fun useSuggestion(text: String) = onDescriptionChange(text)

    fun generate(onCreated: (Long) -> Unit) {
        val description = _state.value.description.trim()
        if (description.length < 10) {
            _state.value = _state.value.copy(
                error = "اكتب وصفًا أوضح (10 أحرف على الأقل): ما التطبيق ولمن وما أهم شاشاته؟"
            )
            return
        }
        _state.value = _state.value.copy(busy = true, error = null,
            status = "أرسل الوصف إلى الخادم الوسيط…")
        viewModelScope.launch {
            when (val result = repo.generateSpec(description)) {
                is BackendResult.Ok -> {
                    try {
                        val id = repo.createFromSpec(result.value, "من وصف نصي")
                        _state.value = _state.value.copy(busy = false,
                            status = "تم إنشاء المشروع من الوصف ✓")
                        onCreated(id)
                    } catch (e: Exception) {
                        _state.value = _state.value.copy(busy = false,
                            error = "تعذّر حفظ المشروع: ${e.message}")
                    }
                }
                is BackendResult.Err ->
                    _state.value = _state.value.copy(busy = false, status = null,
                        error = result.arabicMessage)
            }
        }
    }
}

@Composable
fun ChatScreen(
    onCreated: (Long) -> Unit,
    onOpenTemplates: () -> Unit,
    vm: ChatViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsState()
    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("صِف فكرتك", style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold)
        Text(
            "اكتب وصف تطبيقك بالعربية أو الإنجليزية. يُرسل الوصف إلى الخادم الوسيط " +
                "ليحوّله إلى مواصفة منظمة، ثم تعاينها وتعدّلها قبل البناء. " +
                "التطبيق نفسه لا يحمل أي مفتاح ذكاء اصطناعي.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "تطبيق مفكرة عربي مع بحث",
                "متجر صغير لمنتجاتي",
                "حجوزات مواعيد لعيادة",
            ).forEach { suggestion ->
                OutlinedButton(
                    onClick = { vm.useSuggestion(suggestion) },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(suggestion) }
            }
        }
        OutlinedTextField(
            value = state.description,
            onValueChange = vm::onDescriptionChange,
            label = { Text("وصف التطبيق") },
            placeholder = { Text("مثال: تطبيق لتتبع مصروفاتي اليومية مع تصنيفات وتقارير…") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
            minLines = 4,
        )
        if (state.busy) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator()
                Text(state.status ?: "جارٍ العمل…")
            }
        }
        state.error?.let { error ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(error, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = onOpenTemplates,
                        modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("البدء من قالب جاهز بدلًا من ذلك")
                    }
                }
            }
        }
        Button(
            onClick = { vm.generate(onCreated) },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("توليد المواصفة والمعاينة") }
    }
}
