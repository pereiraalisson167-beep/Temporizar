package br.com.temporizar.app.data

import androidx.room.withTransaction
import br.com.temporizar.app.domain.cleanName
import br.com.temporizar.app.domain.taskKeyOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.util.UUID

/** Projetos (categorias): criar, renomear, excluir e ligar às sessões. */
class ProjectStore(private val db: AppDatabase) {

    private val dao = db.projects()

    fun observeAll(): Flow<List<Project>> = dao.observeAll()

    /** Do usado mais recentemente para o menos; os nunca usados por último, em ordem alfabética. */
    fun observeByRecentUse(): Flow<List<Project>> =
        combine(dao.observeAll(), dao.observeLastUse()) { all, uses ->
            val last = uses.associate { it.id to it.lastAt }
            all.sortedWith(
                compareByDescending<Project> { last[it.id] ?: Long.MIN_VALUE }.thenBy { it.name.lowercase() }
            )
        }

    /** Cria o projeto; se já existe um com o mesmo nome, devolve esse. Nome vazio: nulo. */
    suspend fun create(name: String): Project? {
        val clean = cleanName(name)
        if (clean.isEmpty()) return null
        val key = taskKeyOf(clean)
        dao.byNameKey(key)?.let { return it }
        val now = System.currentTimeMillis()
        val project = Project(uuid = UUID.randomUUID().toString(), name = clean, nameKey = key, createdAt = now, updatedAt = now)
        return project.copy(id = dao.insert(project))
    }

    /** Renomeia; devolve false se já existe outro projeto com esse nome (ou se o nome está vazio). */
    suspend fun rename(id: Long, name: String): Boolean {
        val clean = cleanName(name)
        if (clean.isEmpty()) return false
        val key = taskKeyOf(clean)
        val other = dao.byNameKey(key)
        if (other != null && other.id != id) return false
        dao.rename(id, clean, key, System.currentTimeMillis())
        return true
    }

    /** Exclui o projeto; as sessões dele continuam no histórico, sem projeto. */
    suspend fun delete(id: Long) {
        db.withTransaction {
            dao.detachSessions(id, System.currentTimeMillis())
            dao.delete(id)
        }
    }

    /** Projeto da última sessão desta atividade, para já sugerir o mesmo. */
    suspend fun lastProjectOf(taskName: String): Long? {
        val key = taskKeyOf(taskName)
        if (key.isEmpty()) return null
        return dao.lastProjectOf(key)?.takeIf { dao.byId(it) != null }
    }

    suspend fun setSessionProject(sessionId: Long, projectId: Long?) {
        dao.setSessionProject(sessionId, projectId, System.currentTimeMillis())
    }
}
