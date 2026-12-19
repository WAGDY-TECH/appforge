package com.appforge

import com.appforge.domain.BackendResult
import com.appforge.domain.BuildRecord
import com.appforge.domain.Project
import com.appforge.domain.ProjectRepository
import com.appforge.domain.SpecVersion
import com.appforge.spec.AppSpec
import com.appforge.spec.SpecJson
import com.appforge.spec.SpecValidator
import com.appforge.ui.chat.ChatViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val NOTES_SPEC = """
{"specVersion":1,"app":{"name":"مفكرتي","packageId":"com.appforge.generated.notes",
"versionName":"1.0","versionCode":1,"locale":"ar","direction":"rtl",
"theme":{"primaryColor":"#9A3412","secondaryColor":"#0F766E","darkMode":"system"}},
"permissions":[],"data":{"entities":[{"id":"note","name":"Note","fields":[
{"id":"id","name":"id","type":"integer","primaryKey":true,"required":true,"searchable":false},
{"id":"title","name":"title","type":"string","primaryKey":false,"required":true,"searchable":true}]}]},
"screens":[{"id":"notesList","title":"ملاحظاتي","type":"list","entity":"note","components":[
{"id":"notes","type":"list","label":"قائمة الملاحظات","action":{"type":"navigate","target":"noteEditor"}},
{"id":"add","type":"fab","label":"ملاحظة جديدة","action":{"type":"create","target":"noteEditor"}}]},
{"id":"noteEditor","title":"تحرير","type":"form","entity":"note","components":[
{"id":"titleField","type":"textField","label":"العنوان","field":"title"},
{"id":"save","type":"button","label":"حفظ","action":{"type":"save"}}]}],
"navigation":{"startScreen":"notesList","routes":[
{"from":"notesList","to":"noteEditor","trigger":"open"}]}}
"""

class SpecValidatorTest {
    private fun spec(): AppSpec = SpecJson.parse(NOTES_SPEC)

    @Test fun validSpecPasses() {
        assertTrue(SpecValidator.validate(spec()).isEmpty())
    }

    @Test fun disallowedPermissionRejected() {
        val s = spec().copy(permissions = listOf("android.permission.READ_SMS"))
        assertTrue(SpecValidator.validate(s).any { it.contains("صلاحية غير مسموحة") })
    }

    @Test fun navigationToMissingScreenRejected() {
        val s = spec().copy(navigation = spec().navigation.copy(startScreen = "ghost"))
        assertTrue(SpecValidator.validate(s).any { it.contains("شاشة البداية") })
    }

    @Test fun reservedPackageSegmentRejected() {
        val s = spec().copy(app = spec().app.copy(packageId = "com.class.notes"))
        assertTrue(SpecValidator.validate(s).any { it.contains("محجوزة") })
    }

    @Test fun duplicateComponentIdRejected() {
        val screens = spec().screens.map { screen ->
            screen.copy(components = screen.components.map { it.copy(id = "same") })
        }
        assertTrue(SpecValidator.validate(spec().copy(screens = screens))
            .any { it.contains("مكوّن مكرر") })
    }

    @Test fun twoPrimaryKeysRejected() {
        val entity = spec().data.entities[0]
        val fields = entity.fields.map { it.copy(primaryKey = true) }
        val s = spec().copy(data = spec().data.copy(
            entities = listOf(entity.copy(fields = fields))))
        assertTrue(SpecValidator.validate(s).any { it.contains("مفتاحًا أساسيًا") })
    }

    @Test fun unknownJsonFieldRejected() {
        val bad = NOTES_SPEC.replace("\"specVersion\":1", "\"specVersion\":1,\"surprise\":true")
        val error = runCatching { SpecValidator.parseAndValidate(bad) }.exceptionOrNull()
        assertNotNull(error)
    }

    @Test fun roundTripPreservesSpec() {
        val s = spec()
        assertEquals(s, SpecJson.parse(SpecJson.encode(s)))
    }
}

private class FakeRepository(
    private val generateResult: BackendResult<AppSpec>,
) : ProjectRepository {
    var createdSpec: AppSpec? = null
    override fun observeProjects(): Flow<List<Project>> = MutableStateFlow(emptyList())
    override fun observeBuilds(): Flow<List<BuildRecord>> = MutableStateFlow(emptyList())
    override fun observeProjectBuilds(projectId: Long): Flow<List<BuildRecord>> =
        MutableStateFlow(emptyList())
    override suspend fun createFromTemplate(templateKey: String): Long = 1L
    override suspend fun createFromSpec(spec: AppSpec, note: String): Long {
        createdSpec = spec; return 42L
    }
    override suspend fun deleteProject(projectId: Long) = Unit
    override suspend fun latestSpec(projectId: Long): SpecVersion? = null
    override fun observeVersions(projectId: Long): Flow<List<SpecVersion>> =
        MutableStateFlow(emptyList())
    override suspend fun saveNewVersion(projectId: Long, spec: AppSpec, note: String) = 2
    override suspend fun restoreVersion(projectId: Long, versionId: Long) = 3
    override suspend fun generateSpec(description: String) = generateResult
    override suspend fun refineSpec(spec: AppSpec, instruction: String) = generateResult
    override suspend fun requestBuild(projectId: Long): BackendResult<BuildRecord> =
        BackendResult.Err("لا خادم")
    override suspend fun refreshBuild(buildId: Long): BackendResult<BuildRecord> =
        BackendResult.Err("لا خادم")
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun shortDescriptionShowsArabicError() {
        val vm = ChatViewModel(FakeRepository(BackendResult.Err("لا خادم")))
        vm.onDescriptionChange("قصير")
        vm.generate { }
        assertTrue(vm.state.value.error!!.contains("وصفًا أوضح"))
    }

    @Test fun noServerErrorIsHonestAndCreatesNothing() = runTest(dispatcher) {
        val repo = FakeRepository(BackendResult.Err("لا يوجد خادم وسيط مضبوط بعد."))
        val vm = ChatViewModel(repo)
        vm.onDescriptionChange("تطبيق مفكرة عربي مع بحث وتصنيفات")
        var createdId: Long? = null
        vm.generate { createdId = it }
        advanceUntilIdle()
        assertEquals(null, createdId)
        assertEquals(null, repo.createdSpec)
        assertTrue(vm.state.value.error!!.contains("لا يوجد خادم"))
    }

    @Test fun generatedSpecCreatesProject() = runTest(dispatcher) {
        val repo = FakeRepository(BackendResult.Ok(SpecJson.parse(NOTES_SPEC)))
        val vm = ChatViewModel(repo)
        vm.onDescriptionChange("تطبيق مفكرة عربي مع بحث وتصنيفات")
        var createdId: Long? = null
        vm.generate { createdId = it }
        advanceUntilIdle()
        assertEquals(42L, createdId)
        assertEquals("مفكرتي", repo.createdSpec!!.app.name)
    }
}
