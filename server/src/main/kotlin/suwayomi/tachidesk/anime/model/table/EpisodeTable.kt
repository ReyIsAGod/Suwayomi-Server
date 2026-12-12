package suwayomi.tachidesk.anime.model.table

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import suwayomi.tachidesk.manga.model.table.columns.truncatingVarchar

object EpisodeTable : IntIdTable() {
    val url = varchar("url", 2048)
    val name = truncatingVarchar("name", 512)
    val dateUpload = long("date_upload").default(0)
    val episodeNumber = float("episode_number").default(-1f)
    val filler = bool("filler").default(false)
    val scanlator = truncatingVarchar("scanlator", 256).nullable()
    val summary = varchar("summary", 2048).nullable()
    val previewUrl = varchar("preview_url", 2048).nullable()
    val sourceOrder = integer("source_order")
    val fetchedAt = long("fetched_at").default(0)
    val anime = reference("anime", AnimeTable, ReferenceOption.CASCADE)
}
