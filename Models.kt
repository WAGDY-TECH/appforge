package com.appforge.domain

import com.appforge.spec.AppSpec
import kotlinx.coroutines.flow.Flow

data class Project(
    val id: Long,
    val name: String,
    val packageId: String,
    val primaryColor: String,
    val createdAt: Long,
    val updatedAt: Long,
    val latestVersion: Int,
    val lastBuildStatus: String?,
)

data class SpecVersion(
    val id: Long,
    val projectId: Long,
    val version: Int,
    val spec: AppSpec,
    val note: String,
    val createdAt: Long,
)

data class BuildRecord(
    val id: Long,
    val projectId: Long,
    val specVersion: Int,
    val remoteId: String?,
    val status: String, // queued|building|succeeded|failed|error
    val message: String?,
    val downloadUrl: String?,
    val sha256: String?,
    val qrContent: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

/** Result of a backend call; never fakes success when the server is absent. */
sealed interface BackendResult<out T> {
    data class Ok<T>(val value: T) : BackendResult<T>
    data class Err(val arabicMessage: String) : BackendResult<Nothing>
}

interface ProjectRepository {
    fun observeProjects(): Flow<List<Project>>
    fun observeBuilds(): Flow<List<BuildRecord>>
    fun observeProjectBuilds(projectId: Long): Flow<List<BuildRecord>>
    suspend fun createFromTemplate(templateKey: String): Long
    suspend fun createFromSpec(spec: AppSpec, note: String): Long
    suspend fun deleteProject(projectId: Long)
    suspend fun latestSpec(projectId: Long): SpecVersion?
    fun observeVersions(projectId: Long): Flow<List<SpecVersion>>
    /** Validates then stores a NEW immutable version. Throws on invalid spec. */
    suspend fun saveNewVersion(projectId: Long, spec: AppSpec, note: String): Int
    suspend fun restoreVersion(projectId: Long, versionId: Long): Int
    suspend fun generateSpec(description: String): BackendResult<AppSpec>
    suspend fun refineSpec(spec: AppSpec, instruction: String): BackendResult<AppSpec>
    suspend fun requestBuild(projectId: Long): BackendResult<BuildRecord>
    suspend fun refreshBuild(buildId: Long): BackendResult<BuildRecord>
}

interface SettingsRepository {
    val themeMode: Flow<String> // system|light|dark
    val language: Flow<String> // ar|en
    val backendBaseUrl: Flow<String>
    suspend fun setThemeMode(value: String)
    suspend fun setLanguage(value: String)
    suspend fun setBackendBaseUrl(value: String)
    suspend fun currentBackendBaseUrl(): String
}
