package br.com.temporizar.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * Projeto (ou categoria) ao qual as sessões pertencem, para somar horas por projeto.
 * `nameKey` é o nome em minúsculas e sem espaços sobrando, para não criar o mesmo projeto duas vezes.
 * Também é o formato dos projetos no arquivo de backup.
 */
@Serializable
@Entity(
    tableName = "projects",
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["nameKey"])
    ]
)
data class Project(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uuid: String,
    val name: String,
    val nameKey: String,
    val createdAt: Long,
    val updatedAt: Long
)
