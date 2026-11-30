package br.com.temporizar.app.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Banco de dados do app.
 *
 * Versão 1: tabela `sessions`.
 * Versão 2: tabela `projects` e coluna `sessions.projectId` (Fase 4).
 *
 * A passagem de uma versão para a outra é gerada pelo Room a partir dos arquivos em app/schemas e
 * mantém o histórico. Ao mudar tabelas: subir a versão, declarar `AutoMigration(from = N, to = N + 1)`
 * e guardar o novo JSON em app/schemas. Nunca usar fallbackToDestructiveMigration: apagaria o histórico.
 */
@Database(
    entities = [Session::class, Project::class],
    version = 2,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2)]
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao
    abstract fun projects(): ProjectDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "temporizar.db")
                .build()
    }
}
