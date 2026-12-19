package com.appforge.ui.projects

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.appforge.domain.Project
import com.appforge.domain.ProjectRepository
import com.appforge.ui.theme.parseHexColor
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class TemplateInfo(val key: String, val title: String, val description: String)

val TEMPLATES = listOf(
    TemplateInfo("notes", "مفكرة", "ملاحظات مع بحث وإضافة وتحرير وحذف"),
    TemplateInfo("store", "متجر صغير", "منتجات بأسعار وأوصاف وبحث"),
    TemplateInfo("bookings", "حجوزات", "مواعيد عملاء وخدمات مع تنبيهات"),
    TemplateInfo("learning", "تعليمي", "دروس ومحتوى وتتبع إنجاز"),
)

@HiltViewModel
class ProjectsViewModel @Inject constructor(
    private val repo: ProjectRepository,
) : ViewModel() {
    val projects: StateFlow<List<Project>> = repo.observeProjects()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val error = MutableStateFlow<String?>(null)

    fun createFromTemplate(key: String, onCreated: (Long) -> Unit) {
        viewModelScope.launch {
            try {
                onCreated(repo.createFromTemplate(key))
            } catch (e: Exception) {
                error.value = "تعذّر إنشاء المشروع من القالب: ${e.message}"
            }
        }
    }

    fun delete(projectId: Long) {
        viewModelScope.launch { repo.deleteProject(projectId) }
    }
}

@Composable
fun ProjectsScreen(
    onOpenProject: (Long) -> Unit,
    onNewFromChat: () -> Unit,
    onOpenTemplates: () -> Unit,
    vm: ProjectsViewModel = hiltViewModel(),
) {
    val projects by vm.projects.collectAsState()
    val error by vm.error.collectAsState()
    var toDelete by remember { mutableStateOf<Project?>(null) }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("مشاريعي", style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold)
        Spacer(Modifier.padding(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onNewFromChat, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("مشروع جديد بالوصف")
            }
            OutlinedButton(onClick = onOpenTemplates, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("القوالب")
            }
        }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(vertical = 8.dp))
        }
        if (projects.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("لا مشاريع بعد", style = MaterialTheme.typography.titleLarge)
                Text("صِف فكرتك الأولى، أو ابدأ من قالب جاهز يعمل دون إنترنت.",
                    style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(projects, key = { it.id }) { project ->
                    Card(onClick = { onOpenProject(project.id) },
                        modifier = Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier.size(48.dp).clip(CircleShape)
                                    .background(parseHexColor(project.primaryColor)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(project.name.take(1),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontWeight = FontWeight.Bold)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(project.name, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${project.packageId} · إصدار المواصفة ${project.latestVersion}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    "آخر تعديل: ${formatDate(project.updatedAt)}" +
                                        (project.lastBuildStatus?.let { " · آخر بناء: ${buildStatusAr(it)}" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            TextButton(onClick = { toDelete = project },
                                modifier = Modifier.heightIn(min = 48.dp)) { Text("حذف") }
                        }
                    }
                }
            }
        }
    }
    toDelete?.let { project ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("حذف «${project.name}»؟") },
            text = { Text("سيُحذف المشروع وكل إصداراته وسجل بنائه نهائيًا من هذا الجهاز.") },
            confirmButton = {
                TextButton(onClick = { vm.delete(project.id); toDelete = null }) {
                    Text("حذف نهائي")
                }
            },
            dismissButton = {
                TextButton(onClick = { toDelete = null }) { Text("إلغاء") }
            },
        )
    }
}

@Composable
fun TemplatesScreen(
    onCreated: (Long) -> Unit,
    vm: ProjectsViewModel = hiltViewModel(),
) {
    val error by vm.error.collectAsState()
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("القوالب الجاهزة", style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold)
        Text("كل قالب مواصفة صالحة قابلة للتعديل، ويعمل دون إنترنت.",
            style = MaterialTheme.typography.bodyMedium)
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(vertical = 8.dp))
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(TEMPLATES, key = { it.key }) { template ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(template.title, style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold)
                        Text(template.description)
                        Button(
                            onClick = { vm.createFromTemplate(template.key, onCreated) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("إنشاء من هذا القالب") }
                    }
                }
            }
        }
    }
}

fun buildStatusAr(status: String): String = when (status) {
    "queued" -> "في الانتظار"
    "building" -> "يبني الآن"
    "succeeded" -> "نجح ✓"
    "failed" -> "فشل"
    "error" -> "خطأ اتصال"
    else -> status
}

fun formatDate(millis: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale("ar")).format(Date(millis))
