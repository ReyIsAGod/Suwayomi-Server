package suwayomi.tachidesk.anime.model.table

import org.jetbrains.exposed.v1.core.dao.id.IdTable

object AnimeSourceTable : IdTable<Long>() {
    override val id = long("id").entityId()
    val name = varchar("name", 128)
    val lang = varchar("lang", 32)
    val extension = reference("extension", AnimeExtensionTable)
    val contentWarning = integer("content_warning").default(0)
}
