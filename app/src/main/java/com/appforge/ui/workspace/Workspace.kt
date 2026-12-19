package com.appforge.ui.workspace

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.appforge.domain.BackendResult
import com.appforge.domain.BuildRecord
import com.appforge.domain.ProjectRepository
import com.appforge.domain.SpecVersion
import com.appforge.spec.AppSpec
import com.appforge.spec.SpecValidator
import com.appforge.ui.preview.SpecPreview
import com.appforge.ui.projects.buildStatusAr
import com.appforge.ui.projects.formatDate
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class WorkspaceUiState(
    val loading: Boolean = true,
    val spec: AppSpec? = null,
    val version: Int = 0,
    val busy: Boolean = false,
    val message: String? = null,
    val error: String? = null,
)

@HiltViewModel
class WorkspaceViewModel @Inject constructor(
    private val repo: ProjectRepository,
    savedState: SavedStateHandle,
) : ViewModel() {
    val projectId: Long = checkNotNull(savedState["projectId"])
    private val _state = MutableStateFlow(WorkspaceUiState())
    val state: StateFlow<WorkspaceUiState> = _state

    val versions: StateFlow<List<SpecVersion>> = repo.observeVersions(projectId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val builds: StateFlow<List<BuildRecord>> = repo.observeProjectBuilds(projectId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init { reload() }

    fun reload() {
        viewModelScope.launch {
            val latest = repo.latestSpec(projectId)
            _state.value = if (latest == null) {
                WorkspaceUiState(loading = false, error = "مشروع غير موجود أو بلا مواصفة.")
            } else {
                WorkspaceUiState(loading = false, spec = latest.spec, version = latest.version)
            }
        }
    }

    /** Local draft edit (not yet saved as a version). */
    fun updateDraft(transform: (AppSpec) -> AppSpec) {
        val current = _state.value.spec ?: return
        _state.value = _state.value.copy(spec = transform(current), message = null, error = null)
    }

    fun saveDraft(note: String = "تعديل يدوي") {
        val spec = _state.value.spec ?: return
        val errors = SpecValidator.validate(spec)
        if (errors.isNotEmpty()) {
            _state.value = _state.value.copy(
                error = "لا يمكن الحفظ، المواصفة غير صالحة: " + errors.joinToString("؛ "))
            return
        }
        _state.value = _state.value.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                val version = repo.saveNewVersion(projectId, spec, note)
                _state.value = _state.value.copy(busy = false, version = version,
                    message = "حُفظ إصدار جديد رقم $version ✓")
            } catch (e: Exception) {
                _state.value = _state.value.copy(busy = false,
                    error = "تعذّر الحفظ: ${e.message}")
            }
        }
    }

    fun restore(versionId: Long) {
        _state.value = _state.value.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                val version = repo.restoreVersion(projectId, versionId)
                val latest = repo.latestSpec(projectId)
                _state.value = _state.value.copy(busy = false, version = version,
                    spec = latest?.spec, message = "استُعيد الإصدار وحُفظ كإصدار $version ✓")
            } catch (e: Exception) {
                _state.value = _state.value.copy(busy = false,
                    error = "تعذّرت الاستعادة: ${e.message}")
            }
        }
    }

    fun refine(instruction: String) {
        val spec = _state.value.spec ?: return
        if (instruction.isBlank()) return
        _state.value = _state.value.copy(busy = true, error = null,
            message = "أرسل الأمر إلى الخادم الوسيط…")
        viewModelScope.launch {
            when (val result = repo.refineSpec(spec, instruction.trim())) {
                is BackendResult.Ok -> {
                    _state.value = _state.value.copy(spec = result.value, busy = false,
                        message = "طُبّق الأمر على المسودة. راجع المعاينة ثم احفظ إصدارًا جديدًا.")
                }
                is BackendResult.Err ->
                    _state.value = _state.value.copy(busy = false, message = null,
                        error = result.arabicMessage)
            }
        }
    }

    fun requestBuild() {
        _state.value = _state.value.copy(busy = true, error = null,
            message = "أطلب البناء من الخادم…")
        viewModelScope.launch {
            when (val result = repo.requestBuild(projectId)) {
                is BackendResult.Ok -> {
                    _state.value = _state.value.copy(busy = false,
                        message = "بدأ البناء: ${buildStatusAr(result.value.status)}")
                    pollBuild(result.value.id)
                }
                is BackendResult.Err ->
                    _state.value = _state.value.copy(busy = false, message = null,
                        error = result.arabicMessage)
            }
        }
    }

    fun refreshBuild(buildId: Long) {
        viewModelScope.launch {
            when (val result = repo.refreshBuild(buildId)) {
                is BackendResult.Ok ->
                    _state.value = _state.value.copy(
                        message = "حالة البناء: ${buildStatusAr(result.value.status)}")
                is BackendResult.Err ->
                    _state.value = _state.value.copy(error = result.arabicMessage)
            }
        }
    }

    /** Poll with backoff until the build reaches a terminal state. */
    private fun pollBuild(buildId: Long) {
        viewModelScope.launch {
            var waitMs = 3_000L
            repeat(40) {
                delay(waitMs)
                val result = repo.refreshBuild(buildId)
                if (result is BackendResult.Ok) {
                    val status = result.value.status
                    _state.value = _state.value.copy(
                        message = "حالة البناء: ${buildStatusAr(status)}")
                    if (status in setOf("succeeded", "failed", "error")) return@launch
                } else {
                    return@launch
                }
                waitMs = minOf(waitMs * 2, 30_000L)
            }
        }
    }
}

@Composable
fun WorkspaceScreen(
    onBack: () -> Unit,
    vm: WorkspaceViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsState()
    val versions by vm.versions.collectAsState()
    val builds by vm.builds.collectAsState()
    val tabs = listOf("معاينة", "تحرير", "بناء", "إصدارات")
    val selectedTab = remember { androidx.compose.runtime.mutableIntStateOf(0) }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("رجوع")
            }
            Column {
                Text(state.spec?.app?.name ?: "مساحة المشروع",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold)
                Text("إصدار المواصفة ${state.version} · ${state.spec?.app?.packageId ?: ""}",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        state.message?.let {
            Text(it, color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.padding(vertical = 4.dp))
        }
        state.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(vertical = 4.dp))
        }
        if (state.loading) {
            CircularProgressIndicator(Modifier.padding(24.dp))
            return@Column
        }
        val spec = state.spec ?: return@Column
        TabRow(selectedTabIndex = selectedTab.intValue) {
            tabs.forEachIndexed { index, title ->
                Tab(selected = selectedTab.intValue == index,
                    onClick = { selectedTab.intValue = index },
                    modifier = Modifier.heightIn(min = 48.dp),
                    text = { Text(title) })
            }
        }
        when (selectedTab.intValue) {
            0 -> SpecPreview(spec, Modifier.fillMaxSize().padding(top = 8.dp))
            1 -> EditorTab(spec, state.busy, vm)
            2 -> BuildTab(builds, state.busy, vm)
            else -> VersionsTab(versions, state.busy, vm)
        }
    }
}

@Composable
private fun EditorTab(spec: AppSpec, busy: Boolean, vm: WorkspaceViewModel) {
    val instruction = remember { androidx.compose.runtime.mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("هوية التطبيق", style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            value = spec.app.name,
            onValueChange = { v -> vm.updateDraft { it.copy(app = it.app.copy(name = v)) } },
            label = { Text("اسم التطبيق") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), singleLine = true,
        )
        OutlinedTextField(
            value = spec.app.packageId,
            onValueChange = { v -> vm.updateDraft { it.copy(app = it.app.copy(packageId = v)) } },
            label = { Text("معرّف الحزمة (مثال: com.example.app)") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), singleLine = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("#9A3412", "#0F766E", "#1D4ED8", "#7C3AED", "#B91C1C").forEach { color ->
                OutlinedButton(
                    onClick = {
                        vm.updateDraft {
                            it.copy(app = it.app.copy(
                                theme = it.app.theme.copy(primaryColor = color)))
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(if (spec.app.theme.primaryColor == color) "● $color" else color) }
            }
        }
        Text("مكوّنات الشاشات (نص، ترتيب، حذف)",
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        spec.screens.forEach { screen ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(screen.title, fontWeight = FontWeight.SemiBold)
                    screen.components.forEachIndexed { index, comp ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(
                                value = comp.label,
                                onValueChange = { v ->
                                    vm.updateDraft { s ->
                                        s.copy(screens = s.screens.map { sc ->
                                            if (sc.id != screen.id) sc else sc.copy(
                                                components = sc.components.map { c ->
                                                    if (c.id == comp.id) c.copy(label = v) else c
                                                })
                                        })
                                    }
                                },
                                label = { Text("${comp.type} · ${comp.id}") },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                singleLine = true,
                            )
                            OutlinedButton(
                                onClick = { moveComponent(vm, screen.id, index, -1) },
                                enabled = index > 0,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("↑") }
                            OutlinedButton(
                                onClick = { moveComponent(vm, screen.id, index, +1) },
                                enabled = index < screen.components.lastIndex,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("↓") }
                            OutlinedButton(
                                onClick = {
                                    vm.updateDraft { s ->
                                        s.copy(screens = s.screens.map { sc ->
                                            if (sc.id != screen.id) sc else sc.copy(
                                                components = sc.components.filter { it.id != comp.id })
                                        })
                                    }
                                },
                                enabled = screen.components.size > 1,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("حذف") }
                        }
                    }
                }
            }
        }
        Text("تعديل بأمر نصي (عبر الخادم الوسيط)",
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            value = instruction.value,
            onValueChange = { instruction.value = it },
            label = { Text("مثال: أضف حقل رقم الهاتف إلى النموذج") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        )
        OutlinedButton(
            onClick = { vm.refine(instruction.value) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("تطبيق الأمر على المسودة") }
        Button(
            onClick = { vm.saveDraft() },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("حفظ كإصدار جديد") }
    }
}

private fun moveComponent(vm: WorkspaceViewModel, screenId: String, index: Int, delta: Int) {
    vm.updateDraft { s ->
        s.copy(screens = s.screens.map { sc ->
            if (sc.id != screenId) sc else {
                val list = sc.components.toMutableList()
                val target = index + delta
                if (target in list.indices) {
                    val item = list.removeAt(index)
                    list.add(target, item)
                }
                sc.copy(components = list)
            }
        })
    }
}

@Composable
private fun BuildTab(builds: List<BuildRecord>, busy: Boolean, vm: WorkspaceViewModel) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "البناء يتم في السحابة عبر الخادم الوسيط (لا يُبنى APK على الهاتف). " +
                "دون خادم مضبوط في الإعدادات ستظهر حالة صريحة ولن يُدّعى نجاح وهمي.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(
            onClick = vm::requestBuild, enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("ابنِ التطبيق (APK موقّع)") }
        if (builds.isEmpty()) {
            Text("لا بناءات بعد لهذا المشروع.")
        }
        builds.forEach { build ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("بناء إصدار ${build.specVersion} · ${buildStatusAr(build.status)}",
                        fontWeight = FontWeight.SemiBold)
                    Text(formatDate(build.createdAt),
                        style = MaterialTheme.typography.bodySmall)
                    build.message?.let { Text(it) }
                    build.sha256?.let { Text("SHA-256: $it",
                        style = MaterialTheme.typography.bodySmall) }
                    val qr = build.qrContent ?: build.downloadUrl
                    if (build.status == "succeeded" && qr != null) {
                        val bitmap = remember(qr) { qrBitmap(qr) }
                        if (bitmap != null) {
                            Image(bitmap.asImageBitmap(), contentDescription = "رمز QR لتنزيل APK",
                                modifier = Modifier.size(192.dp))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (build.status in setOf("queued", "building")) {
                            OutlinedButton(onClick = { vm.refreshBuild(build.id) },
                                modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("تحديث الحالة")
                            }
                        }
                        build.downloadUrl?.let { url ->
                            Button(
                                onClick = {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("تنزيل APK") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VersionsTab(versions: List<SpecVersion>, busy: Boolean, vm: WorkspaceViewModel) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("كل تعديل إصدار جديد غير مدمّر. الاستعادة تنشئ إصدارًا جديدًا من القديم.",
            style = MaterialTheme.typography.bodyMedium)
        versions.forEach { version ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("إصدار ${version.version} · ${version.spec.app.name}",
                            fontWeight = FontWeight.SemiBold)
                        Text("${version.note} · ${formatDate(version.createdAt)}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(
                        onClick = { vm.restore(version.id) }, enabled = !busy,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("استعادة") }
                }
            }
        }
    }
}

/** Pure QR encoding (ZXing); unit-testable without a device. */
fun qrMatrix(content: String, size: Int = 512) =
    QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)

/** Real QR bitmap from server-provided content (ZXing). */
fun qrBitmap(content: String, size: Int = 512): Bitmap? = try {
    val matrix = qrMatrix(content, size)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    for (x in 0 until size) for (y in 0 until size) {
        bitmap.setPixel(x, y,
            if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    }
    bitmap
} catch (e: Exception) {
    null
}
