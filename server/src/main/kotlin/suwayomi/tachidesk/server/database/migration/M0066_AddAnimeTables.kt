package suwayomi.tachidesk.server.database.migration

import de.neonew.exposed.migrations.helpers.AddTableMigration
import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.dao.id.IdTable
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable

@Suppress("ClassName", "unused")
class M0066_AddAnimeTables : AddTableMigration() {
    private class AnimeExtensionTable : IntIdTable() {
        init {
            varchar("apk_name", 1024).nullable()
            varchar("name", 128)
            varchar("pkg_name", 128)
            varchar("version_name", 16)
            long("version_code")
            varchar("lang", 32)
            integer("content_warning").default(0)
            bool("is_installed").default(false)
            bool("has_update").default(false)
            bool("is_obsolete").default(false)
            varchar("class_name", 1024).default("")
            varchar("signature_hash", 128).nullable()
            varchar("extension_lib", 16).nullable()
        }
    }

    private class AnimeSourceTable(
        extensionTable: AnimeExtensionTable,
    ) : IdTable<Long>() {
        override val id = long("id").entityId()

        init {
            varchar("name", 128)
            varchar("lang", 32)
            reference("extension", extensionTable)
            integer("content_warning").default(0)
        }
    }

    private class AnimeTable : IntIdTable() {
        init {
            varchar("url", 2048)
            varchar("title", 512)
            bool("initialized").default(false)
            varchar("artist", 4096).nullable()
            varchar("author", 4096).nullable()
            varchar("description", 4096).nullable()
            varchar("genre", 4096).nullable()
            integer("status").default(0)
            double("season_number").default(-1.0)
            varchar("thumbnail_url", 2048).nullable()
            varchar("background_url", 2048).nullable()
            long("source")
            long("last_fetched_at").default(0)
            long("episodes_last_fetched_at").default(0)
        }
    }

    private class EpisodeTable(
        animeTable: AnimeTable,
    ) : IntIdTable() {
        init {
            varchar("url", 2048)
            varchar("name", 512)
            long("date_upload").default(0)
            float("episode_number").default(-1f)
            bool("filler").default(false)
            varchar("scanlator", 256).nullable()
            varchar("summary", 2048).nullable()
            varchar("preview_url", 2048).nullable()
            integer("source_order")
            long("fetched_at").default(0)
            reference("anime", animeTable, ReferenceOption.CASCADE)
        }
    }

    override val tables: Array<Table>
        get() {
            val extensionTable = AnimeExtensionTable()
            val sourceTable = AnimeSourceTable(extensionTable)
            val animeTable = AnimeTable()
            val episodeTable = EpisodeTable(animeTable)
            return arrayOf(extensionTable, sourceTable, animeTable, episodeTable)
        }
}
