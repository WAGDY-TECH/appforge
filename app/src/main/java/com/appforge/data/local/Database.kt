package com.appforge.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val packageId: String,
    val primaryColor: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "spec_versions",
    foreignKeys = [ForeignKey(
        entity = ProjectEntity::class, parentColumns = ["id"],
        childColumns = ["projectId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("projectId")],
)
data class SpecVersionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long,
    val version: Int,
    val specJson: String,
    val note: String,
    val createdAt: Long,
)

@Entity(
    tableName = "builds",
    foreignKeys = [ForeignKey(
        entity = ProjectEntity::class, parentColumns = ["id"],
        childColumns = ["projectId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("projectId")],
)
data class BuildEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long,
    val specVersion: Int,
    val remoteId: String?,
    val status: String,
    val message: String?,
    val downloadUrl: String?,
    val sha256: String?,
    val qrContent: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

data class ProjectRow(
    val id: Long, val name: String, val packageId: String,
    val primaryColor: String, val createdAt: Long, val updatedAt: Long,
    val latestVersion: Int, val lastBuildStatus: String?,
)

@Dao
interface AppForgeDao {
    @Query(
        """SELECT p.id, p.name, p.packageId, p.primaryColor, p.createdAt, p.updatedAt,
           COALESCE((SELECT MAX(version) FROM spec_versions WHERE projectId = p.id), 0) AS latestVersion,
           (SELECT status FROM builds WHERE projectId = p.id ORDER BY createdAt DESC LIMIT 1) AS lastBuildStatus
           FROM projects p ORDER BY p.updatedAt DESC"""
    )
    fun observeProjects(): Flow<List<ProjectRow>>

    @Insert suspend fun insertProject(project: ProjectEntity): Long
    @Query("DELETE FROM projects WHERE id = :projectId")
    suspend fun deleteProject(projectId: Long)

    @Query("UPDATE projects SET name = :name, packageId = :packageId, primaryColor = :color, updatedAt = :now WHERE id = :projectId")
    suspend fun updateProjectMeta(projectId: Long, name: String, packageId: String, color: String, now: Long)

    @Insert suspend fun insertVersion(version: SpecVersionEntity): Long

    @Query("SELECT * FROM spec_versions WHERE projectId = :projectId ORDER BY version DESC LIMIT 1")
    suspend fun latestVersion(projectId: Long): SpecVersionEntity?

    @Query("SELECT * FROM spec_versions WHERE projectId = :projectId ORDER BY version DESC")
    fun observeVersions(projectId: Long): Flow<List<SpecVersionEntity>>

    @Query("SELECT * FROM spec_versions WHERE id = :versionId")
    suspend fun versionById(versionId: Long): SpecVersionEntity?

    @Insert suspend fun insertBuild(build: BuildEntity): Long

    @Query("SELECT * FROM builds ORDER BY createdAt DESC")
    fun observeBuilds(): Flow<List<BuildEntity>>

    @Query("SELECT * FROM builds WHERE projectId = :projectId ORDER BY createdAt DESC")
    fun observeProjectBuilds(projectId: Long): Flow<List<BuildEntity>>

    @Query("SELECT * FROM builds WHERE id = :buildId")
    suspend fun buildById(buildId: Long): BuildEntity?

    @Query(
        """UPDATE builds SET remoteId = :remoteId, status = :status, message = :message,
           downloadUrl = :downloadUrl, sha256 = :sha256, qrContent = :qrContent,
           updatedAt = :now WHERE id = :buildId"""
    )
    suspend fun updateBuild(
        buildId: Long, remoteId: String?, status: String, message: String?,
        downloadUrl: String?, sha256: String?, qrContent: String?, now: Long,
    )
}

@Database(
    entities = [ProjectEntity::class, SpecVersionEntity::class, BuildEntity::class],
    version = 1, exportSchema = false,
)
abstract class AppForgeDatabase : RoomDatabase() {
    abstract fun dao(): AppForgeDao
}
