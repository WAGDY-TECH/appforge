package com.appforge

import androidx.lifecycle.SavedStateHandle
import com.appforge.data.mapBackendError
import com.appforge.domain.BackendResult
import com.appforge.domain.BuildRecord
import com.appforge.domain.Project
import com.appforge.domain.ProjectRepository
import com.appforge.domain.SpecVersion
import com.appforge.spec.AppSpec
import com.appforge.spec.SpecJson
import com.appforge.spec.SpecValidator
import com.appforge.ui.projects.TEMPLATES
import com.appforge.ui.projects.buildStatusAr
import com.appforge.ui.workspace.WorkspaceViewModel
import com.appforge.ui.workspace.qrMatrix
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

private fun notesSpec(): AppSpec {
    val text = File("src/main/assets/templates/notes.json").readText()
    return SpecJson.parse(text)
}

class TemplatesTest {
    @Test fun fourTemplatesListed() {
        assertEquals(listOf("notes", "store", "bookings", "learning"),
            TEMPLATES.map { it.key })
    }

    @Test fun allTemplateAssetsAreValidSpecs() {
        for (template in TEMPLATES) {
            val file = File("src/main/assets/templates/${template.key}.json")
            assertTrue("missing ${file.path}", file.exists())
            val spec = SpecValidator.parseAndValidate(file.readText())
            assertTrue(spec.screens.isNotEmpty())
            assertTrue(spec.permissions.all { it in SpecValidator.ALLOWED_PERMISSIONS })
        }
    }

    @Test fun templatePackageIdsAreUnique() {
        val ids = TEMPLATES.map {
            SpecJson.parse(File("src/main/assets/templates/${it.key}.json").readText())
                .app.packageId
        }
        assertEquals(ids.size, ids.toSet().size)
    }
}

class SpecValidatorEdgeTest {
    @Test fun duplicatePermissionRejected() {
        val s = notesSpec().copy(permissions = listOf(
            "android.permission.INTERNET", "android.permission.INTERNET"))
        assertTrue(SpecValidator.validate(s).any { it.contains("مكررة") })
    }

    @Test fun allowedPermissionsPass() {
        val s = notesSpec().copy(permissions = listOf(
            "android.permission.INTERNET", "android.permission.CAMERA"))
        assertTrue(SpecValidator.validate(s).isEmpty())
    }

    @Test fun searchableNonStringRejected() {
        val entity = notesSpec().data.entities[0]
        val fields = entity.fields.map {
            if (it.primaryKey) it.copy(searchable = true) else it
        }
        val s = notesSpec().copy(data = notesSpec().data.copy(
            entities = listOf(entity.copy(fields = fields))))
        assertTrue(SpecValidator.validate(s).any { it.contains("قابل للبحث") })
    }

    @Test fun noPrimaryKeyRejected() {
        val entity = notesSpec().data.entities[0]
        val fields = entity.fields.map { it.copy(primaryKey = false) }
        val s = notesSpec().copy(data = notesSpec().data.copy(
            entities = listOf(entity.copy(fields = fields))))
        assertTrue(SpecValidator.validate(s).any { it.contains("مفتاحًا أساسيًا") })
    }

    @Test fun screenUnknownEntityRejected() {
        val screens = notesSpec().screens.mapIndexed { i, screen ->
            if (i == 0) screen.copy(entity = "ghost") else screen
        }
        assertTrue(SpecValidator.validate(notesSpec().copy(screens = screens))
            .any { it.contains("كيان غير موجود") })
    }

    @Test fun navigateToMissingScreenRejected() {
        val screens = notesSpec().screens.map { screen ->
            screen.copy(components = screen.components.map { comp ->
                val action = comp.action
                if (action?.type == "navigate") {
                    comp.copy(action = action.copy(target = "ghost"))
                } else comp
            })
        }
        assertTrue(SpecValidator.validate(notesSpec().copy(screens = screens))
            .any { it.contains("شاشة غير موجودة") })
    }

    @Test fun blankLabelRejected() {
        val screens = notesSpec().screens.mapIndexed { i, screen ->
            if (i == 0) screen.copy(components = screen.components.mapIndexed { j, c ->
                if (j == 0) c.copy(label = "  ") else c
            }) else screen
        }
        assertTrue(SpecValidator.validate(notesSpec().copy(screens = screens))
            .any { it.contains("نص مكوّن غير صالح") })
    }

    @Test fun badColorDirectionDarkModeRejected() {
        val app = notesSpec().app
        val s = notesSpec().copy(app = app.copy(
            direction = "sideways",
            theme = app.theme.copy(primaryColor = "orange", darkMode = "auto")))
        val errors = SpecValidator.validate(s)
        assertTrue(errors.any { it.contains("direction") })
        assertTrue(errors.any { it.contains("لون أساسي") })
        assertTrue(errors.any { it.contains("darkMode") })
    }

    @Test fun malformedJsonRejectedWithArabicMessage() {
        val error = runCatching { SpecValidator.parseAndValidate("{not json") }
            .exceptionOrNull()
        assertNotNull(error)
        assertTrue(error!!.message!!.contains("غير صالحة"))
    }

    @Test fun componentEditRoundTrip() {
        // Simulate the visual editor: rename a component label and reorder.
        val spec = notesSpec()
        val screen = spec.screens[0]
        val edited = screen.copy(components = screen.components
            .mapIndexed { i, c -> if (i == 0) c.copy(label = "ابحث هنا") else c }
            .reversed())
        val newSpec = spec.copy(screens = listOf(edited) + spec.screens.drop(1))
        assertTrue(SpecValidator.validate(newSpec).isEmpty())
        assertEquals(newSpec, SpecJson.parse(SpecJson.encode(newSpec)))
    }
}

class BackendErrorMappingTest {
    @Test fun httpErrorShowsCode() {
        val body = "".toResponseBody("application/json".toMediaType())
        val error = mapBackendError(HttpException(Response.error<Any>(500, body)))
        assertTrue(error.arabicMessage.contains("500"))
    }

    @Test fun ioErrorShowsConnectionMessage() {
        val error = mapBackendError(IOException("timeout"))
        assertTrue(error.arabicMessage.contains("تعذّر الاتصال"))
    }

    @Test fun unknownErrorIsHonest() {
        val error = mapBackendError(IllegalStateException("boom"))
        assertTrue(error.arabicMessage.contains("boom"))
    }
}

class QrAndStatusTest {
    @Test fun qrMatrixEncodesContent() {
        val matrix = qrMatrix("https://example.com/app.apk", 256)
        assertEquals(256, matrix.width)
        assertEquals(256, matrix.height)
        var black = 0
        for (x in 0 until matrix.width) for (y in 0 until matrix.height) {
            if (matrix[x, y]) black++
        }
        assertTrue("QR must contain black modules", black > 100)
    }

    @Test fun buildStatusesTranslated() {
        assertEquals("في الانتظار", buildStatusAr("queued"))
        assertEquals("يبني الآن", buildStatusAr("building"))
        assertEquals("نجح ✓", buildStatusAr("succeeded"))
        assertEquals("فشل", buildStatusAr("failed"))
        assertEquals("mystery", buildStatusAr("mystery"))
    }
}

private class WorkspaceFakeRepository(
    private val latest: SpecVersion?,
    private val refineResult: BackendResult<AppSpec> =
        BackendResult.Err("لا يوجد خادم وسيط مضبوط بعد."),
    private val buildResult: BackendResult<BuildRecord> =
        BackendResult.Err("لا يوجد خادم وسيط مضبوط بعد."),
) : ProjectRepository {
    var savedSpec: AppSpec? = null
    override fun observeProjects(): Flow<List<Project>> = MutableStateFlow(emptyList())
    override fun observeBuilds(): Flow<List<BuildRecord>> = MutableStateFlow(emptyList())
    override fun observeProjectBuilds(projectId: Long): Flow<List<BuildRecord>> =
        MutableStateFlow(emptyList())
    override suspend fun createFromTemplate(templateKey: String): Long = 1L
    override suspend fun createFromSpec(spec: AppSpec, note: String): Long = 1L
    override suspend fun deleteProject(projectId: Long) = Unit
    override suspend fun latestSpec(projectId: Long): SpecVersion? = latest
    override fun observeVersions(projectId: Long): Flow<List<SpecVersion>> =
        MutableStateFlow(listOfNotNull(latest))
    override suspend fun saveNewVersion(projectId: Long, spec: AppSpec, note: String): Int {
        savedSpec = spec; return (latest?.version ?: 0) + 1
    }
    override suspend fun restoreVersion(projectId: Long, versionId: Long): Int = 9
    override suspend fun generateSpec(description: String): BackendResult<AppSpec> =
        refineResult
    override suspend fun refineSpec(spec: AppSpec, instruction: String) = refineResult
    override suspend fun requestBuild(projectId: Long) = buildResult
    override suspend fun refreshBuild(buildId: Long) = buildResult
}

@OptIn(ExperimentalCoroutinesApi::class)
class WorkspaceViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    private fun version() = SpecVersion(1L, 7L, 3, notesSpec(), "أول", 0L)

    private fun vm(repo: WorkspaceFakeRepository) =
        WorkspaceViewModel(repo, SavedStateHandle(mapOf("projectId" to 7L)))

    @Test fun loadsLatestSpec() = runTest(dispatcher) {
        val vm = vm(WorkspaceFakeRepository(version()))
        advanceUntilIdle()
        assertEquals(3, vm.state.value.version)
        assertEquals("مفكرتي", vm.state.value.spec!!.app.name)
    }

    @Test fun missingProjectShowsError() = runTest(dispatcher) {
        val vm = vm(WorkspaceFakeRepository(null))
        advanceUntilIdle()
        assertTrue(vm.state.value.error!!.contains("غير موجود"))
    }

    @Test fun invalidDraftCannotBeSaved() = runTest(dispatcher) {
        val repo = WorkspaceFakeRepository(version())
        val vm = vm(repo)
        advanceUntilIdle()
        vm.updateDraft { it.copy(permissions = listOf("android.permission.READ_SMS")) }
        vm.saveDraft()
        advanceUntilIdle()
        assertEquals(null, repo.savedSpec)
        assertTrue(vm.state.value.error!!.contains("غير صالحة"))
    }

    @Test fun validDraftSavesNewVersion() = runTest(dispatcher) {
        val repo = WorkspaceFakeRepository(version())
        val vm = vm(repo)
        advanceUntilIdle()
        vm.updateDraft { it.copy(app = it.app.copy(name = "مفكرتي الجديدة")) }
        vm.saveDraft()
        advanceUntilIdle()
        assertEquals("مفكرتي الجديدة", repo.savedSpec!!.app.name)
        assertEquals(4, vm.state.value.version)
    }

    @Test fun refineWithoutServerShowsHonestError() = runTest(dispatcher) {
        val vm = vm(WorkspaceFakeRepository(version()))
        advanceUntilIdle()
        vm.refine("أضف شاشة إعدادات")
        advanceUntilIdle()
        assertTrue(vm.state.value.error!!.contains("لا يوجد خادم"))
    }

    @Test fun buildWithoutServerShowsHonestError() = runTest(dispatcher) {
        val vm = vm(WorkspaceFakeRepository(version()))
        advanceUntilIdle()
        vm.requestBuild()
        advanceUntilIdle()
        assertTrue(vm.state.value.error!!.contains("لا يوجد خادم"))
    }
}
