package suwayomi.tachidesk.anime.model.table

import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import suwayomi.tachidesk.manga.model.table.columns.truncatingVarchar
import suwayomi.tachidesk.manga.model.table.columns.unlimitedVarchar

object AnimeTable : IntIdTable() {
    val url = varchar("url", 2048)
    val title = truncatingVarchar("title", 512)
    val initialized = bool("initialized").default(false)
    val artist = unlimitedVarchar("artist").nullable()
    val author = unlimitedVarchar("author").nullable()
    val description = unlimitedVarchar("description").nullable()
    val genre = unlimitedVarchar("genre").nullable()
    val status = integer("status").default(0)
    val seasonNumber = double("season_number").default(-1.0)
    val thumbnailUrl = varchar("thumbnail_url", 2048).nullable()
    val backgroundUrl = varchar("background_url", 2048).nullable()
    val sourceReference = long("source")
    val lastFetchedAt = long("last_fetched_at").default(0)
    val episodesLastFetchedAt = long("episodes_last_fetched_at").default(0)
}
