package br.com.temporizar.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Projetos (categorias) e a ligação das sessões com eles. */
@Dao
interface ProjectDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(project: Project): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(projects: List<Project>)

    @Query("SELECT * FROM projects ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<Project>>

    @Query("SELECT * FROM projects ORDER BY id")
    suspend fun all(): List<Project>

    @Query("SELECT * FROM projects WHERE nameKey = :nameKey LIMIT 1")
    suspend fun byNameKey(nameKey: String): Project?

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun byId(id: Long): Project?

    @Query("UPDATE projects SET name = :name, nameKey = :nameKey, updatedAt = :now WHERE id = :id")
    suspend fun rename(id: Long, name: String, nameKey: String, now: Long): Int

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("DELETE FROM projects")
    suspend fun deleteAll()

    /** Último uso de cada projeto, para mostrar os mais usados primeiro. */
    @Query("SELECT projectId AS id, MAX(startedAtWall) AS lastAt FROM sessions WHERE projectId IS NOT NULL GROUP BY projectId")
    fun observeLastUse(): Flow<List<ProjectUse>>

    /** Projeto da última sessão desta atividade (para já sugerir o mesmo). */
    @Query("SELECT projectId FROM sessions WHERE taskKey = :taskKey ORDER BY startedAtWall DESC LIMIT 1")
    suspend fun lastProjectOf(taskKey: String): Long?

    @Query("UPDATE sessions SET projectId = :projectId, updatedAt = :now WHERE id = :sessionId")
    suspend fun setSessionProject(sessionId: Long, projectId: Long?, now: Long): Int

    /** Ao excluir um projeto, as sessões continuam, só que sem projeto. */
    @Query("UPDATE sessions SET projectId = NULL, updatedAt = :now WHERE projectId = :projectId")
    suspend fun detachSessions(projectId: Long, now: Long): Int
}

data class ProjectUse(val id: Long, val lastAt: Long)
