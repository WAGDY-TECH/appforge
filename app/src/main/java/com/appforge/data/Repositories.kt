package com.appforge.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.appforge.data.local.AppForgeDao
import com.appforge.data.local.BuildEntity
import com.appforge.data.local.ProjectEntity
import com.appforge.data.local.SpecVersionEntity
import com.appforge.data.remote.AppForgeApi
import com.appforge.data.remote.BuildResponse
import com.appforge.data.remote.CreateBuildRequest
import com.appforge.data.remote.GenerateSpecRequest
import com.appforge.data.remote.RefineSpecRequest
import com.appforge.domain.BackendResult
import com.appforge.domain.BuildRecord
import com.appforge.domain.Project
import com.appforge.domain.ProjectRepository
import com.appforge.domain.SettingsRepository
import com.appforge.domain.SpecVersion
import com.appforge.spec.AppSpec
import com.appforge.spec.SpecJson
import com.appforge.spec.SpecValidator
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

private val Context.dataStore by preferencesDataStore(name = "settings")

@Singleton
class SettingsRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : SettingsRepository {
    private val themeKey = stringPreferencesKey("themeMode")
    private val langKey = stringPreferencesKey("language")
    private val urlKey = stringPreferencesKey("backendBaseUrl")

    override val themeMode: Flow<String> =
        context.dataStore.data.map { it[themeKey] ?: "system" }
    override val language: Flow<String> =
        context.dataStore.data.map { it[langKey] ?: "ar" }
    override val backendBaseUrl: Flow<String> =
        context.dataStore.data.map { it[urlKey] ?: "" }

    override suspend fun setThemeMode(value: String) {
        context.dataStore.edit { it[themeKey] = value }
    }

    override suspend fun setLanguage(value: String) {
        context.dataStore.edit { it[langKey] = value }
    }

    override suspend fun setBackendBaseUrl(value: String) {
        context.dataStore.edit { it[urlKey] = value.trim() }
    }

    override suspend fun currentBackendBaseUrl(): String = backendBaseUrl.first()
}

/** Builds a Retrofit client per call so the configurable base URL is honored. */
class ApiFactory @Inject constructor() {
    fun create(baseUrl: String): AppForgeApi {
        val normalized = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
        val json = Json { ignoreUnknownKeys = true }
        return Retrofit.Builder()
            .baseUrl(normalized)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(AppForgeApi::class.java)
    }
}

@Singleton
class ProjectRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: AppForgeDao,
    private val settings: SettingsRepository,
    private val apiFactory: ApiFactory,
) : ProjectRepository {

    override fun observeProjects(): Flow<List<Project>> =
        dao.observeProjects().map { rows ->
            rows.map {
                Project(it.id, it.name, it.packageId, it.primaryColor,
                    it.createdAt, it.updatedAt, it.latestVersion, it.lastBuildStatus)
            }
        }

    override fun observeBuilds(): Flow<List<BuildRecord>> =
        dao.observeBuilds().map { list -> list.map { it.toDomain() } }

    override fun observeProjectBuilds(projectId: Long): Flow<List<BuildRecord>> =
        dao.observeProjectBuilds(projectId).map { list -> list.map { it.toDomain() } }

    override suspend fun createFromTemplate(templateKey: String): Long {
        val text = context.assets.open("templates/$templateKey.json")
            .bufferedReader().use { it.readText() }
        val spec = SpecValidator.parseAndValidate(text)
        return createFromSpec(spec, "من قالب $templateKey")
    }

    override suspend fun createFromSpec(spec: AppSpec, note: String): Long {
        val errors = SpecValidator.validate(spec)
        require(errors.isEmpty()) { errors.joinToString("؛ ") }
        val now = System.currentTimeMillis()
        val projectId = dao.insertProject(
            ProjectEntity(name = spec.app.name, packageId = spec.app.packageId,
                primaryColor = spec.app.theme.primaryColor, createdAt = now, updatedAt = now)
        )
        dao.insertVersion(
            SpecVersionEntity(projectId = projectId, version = 1,
                specJson = SpecJson.encode(spec), note = note, createdAt = now)
        )
        return projectId
    }

    override suspend fun deleteProject(projectId: Long) = dao.deleteProject(projectId)

    override suspend fun latestSpec(projectId: Long): SpecVersion? =
        dao.latestVersion(projectId)?.toDomain()

    override fun observeVersions(projectId: Long): Flow<List<SpecVersion>> =
        dao.observeVersions(projectId).map { list -> list.map { it.toDomain() } }

    override suspend fun saveNewVersion(projectId: Long, spec: AppSpec, note: String): Int {
        val errors = SpecValidator.validate(spec)
        require(errors.isEmpty()) { "مواصفة مرفوضة: " + errors.joinToString("؛ ") }
        val next = (dao.latestVersion(projectId)?.version ?: 0) + 1
        val now = System.currentTimeMillis()
        dao.insertVersion(
            SpecVersionEntity(projectId = projectId, version = next,
                specJson = SpecJson.encode(spec), note = note, createdAt = now)
        )
        dao.updateProjectMeta(projectId, spec.app.name, spec.app.packageId,
            spec.app.theme.primaryColor, now)
        return next
    }

    override suspend fun restoreVersion(projectId: Long, versionId: Long): Int {
        val old = dao.versionById(versionId)
            ?: throw IllegalArgumentException("إصدار غير موجود")
        require(old.projectId == projectId) { "الإصدار لا يخص هذا المشروع" }
        return saveNewVersion(projectId, SpecJson.parse(old.specJson),
            "استعادة الإصدار ${old.version}")
    }

    // ---- Backend (honest errors; no fake success) ----

    private suspend fun api(): AppForgeApi? {
        val url = settings.currentBackendBaseUrl()
        if (url.isBlank()) return null
        // HTTPS only (stage-8 review): cleartext is also blocked in the manifest.
        if (!url.startsWith("https://")) return null
        return try { apiFactory.create(url) } catch (e: Exception) { null }
    }

    private fun noServer(): BackendResult.Err = BackendResult.Err(
        "لا يوجد خادم وسيط مضبوط بعد. اضبط عنوان الخادم في الإعدادات، " +
            "أو ابدأ من قالب جاهز يعمل دون إنترنت."
    )

    private fun mapError(e: Exception): BackendResult.Err = mapBackendError(e)

    override suspend fun generateSpec(description: String): BackendResult<AppSpec> {
        val client = api() ?: return noServer()
        return try {
            val spec = client.generateSpec(GenerateSpecRequest(description)).spec
            val errors = SpecValidator.validate(spec)
            if (errors.isEmpty()) BackendResult.Ok(spec)
            else BackendResult.Err("أعاد الخادم مواصفة غير صالحة: " + errors.joinToString("؛ "))
        } catch (e: Exception) { mapError(e) }
    }

    override suspend fun refineSpec(spec: AppSpec, instruction: String): BackendResult<AppSpec> {
        val client = api() ?: return noServer()
        return try {
            val refined = client.refineSpec(RefineSpecRequest(spec, instruction)).spec
            val errors = SpecValidator.validate(refined)
            if (errors.isEmpty()) BackendResult.Ok(refined)
            else BackendResult.Err("أعاد الخادم مواصفة غير صالحة: " + errors.joinToString("؛ "))
        } catch (e: Exception) { mapError(e) }
    }

    override suspend fun requestBuild(projectId: Long): BackendResult<BuildRecord> {
        val latest = latestSpec(projectId)
            ?: return BackendResult.Err("لا توجد مواصفة لهذا المشروع بعد.")
        val client = api() ?: return noServer()
        val now = System.currentTimeMillis()
        val localId = dao.insertBuild(
            BuildEntity(projectId = projectId, specVersion = latest.version,
                remoteId = null, status = "queued", message = "أُرسل الطلب إلى الخادم…",
                downloadUrl = null, sha256 = null, qrContent = null,
                createdAt = now, updatedAt = now)
        )
        return try {
            val resp = client.createBuild(CreateBuildRequest(latest.spec))
            applyBuildResponse(localId, resp)
            BackendResult.Ok(dao.buildById(localId)!!.toDomain())
        } catch (e: Exception) {
            val err = mapError(e)
            dao.updateBuild(localId, null, "error", err.arabicMessage, null, null, null,
                System.currentTimeMillis())
            err
        }
    }

    override suspend fun refreshBuild(buildId: Long): BackendResult<BuildRecord> {
        val build = dao.buildById(buildId)
            ?: return BackendResult.Err("سجل بناء غير موجود.")
        val remoteId = build.remoteId
            ?: return BackendResult.Err("هذا البناء لم يصل إلى الخادم أصلًا: ${build.message ?: ""}")
        val client = api() ?: return noServer()
        return try {
            val resp = client.getBuild(remoteId)
            applyBuildResponse(buildId, resp)
            BackendResult.Ok(dao.buildById(buildId)!!.toDomain())
        } catch (e: Exception) { mapError(e) }
    }

    private suspend fun applyBuildResponse(localId: Long, resp: BuildResponse) {
        dao.updateBuild(localId, resp.id, resp.status, resp.message,
            resp.downloadUrl, resp.sha256, resp.qrContent, System.currentTimeMillis())
    }

    private fun SpecVersionEntity.toDomain() = SpecVersion(
        id, projectId, version, SpecJson.parse(specJson), note, createdAt,
    )

    private fun BuildEntity.toDomain() = BuildRecord(
        id, projectId, specVersion, remoteId, status, message,
        downloadUrl, sha256, qrContent, createdAt, updatedAt,
    )
}

/** Maps backend failures to honest Arabic messages; unit-testable. */
internal fun mapBackendError(e: Exception): BackendResult.Err = when (e) {
    is HttpException -> BackendResult.Err(
        "رفض الخادم الطلب (رمز ${e.code()}). تحقق من العنوان أو حاول لاحقًا."
    )
    is IOException -> BackendResult.Err(
        "تعذّر الاتصال بالخادم. تحقق من الإنترنت وعنوان الخادم في الإعدادات."
    )
    else -> BackendResult.Err("حدث خطأ غير متوقع: ${e.message ?: e.javaClass.simpleName}")
}
