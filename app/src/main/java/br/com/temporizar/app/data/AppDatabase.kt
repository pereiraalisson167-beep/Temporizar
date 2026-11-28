package br.com.temporizar.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Banco de dados do app.
 *
 * Versão 1: tabela `sessions`.
 *
 * Ao mudar tabelas: subir a versão, declarar `AutoMigration(from = N, to = N + 1)` e guardar o
 * novo JSON em app/schemas. Nunca usar fallbackToDestructiveMigration: apagaria o histórico.
 */
@Database(entities = [Session::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "temporizar.db")
                .build()
    }
}
