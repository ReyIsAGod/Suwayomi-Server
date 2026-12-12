package suwayomi.tachidesk.server.database.migration

import de.neonew.exposed.migrations.helpers.SQLMigration

@Suppress("ClassName", "unused")
class M0067_AddAnimeExtensionStoreColumns : SQLMigration() {
    override val sql: String =
        """
        ALTER TABLE ANIMEEXTENSION ADD COLUMN store_index_url VARCHAR(2048);
        ALTER TABLE ANIMEEXTENSION ADD COLUMN apk_url VARCHAR(2048);
        ALTER TABLE ANIMEEXTENSION ADD COLUMN icon_url VARCHAR(2048);
        CREATE INDEX animeextension_store_index_url ON ANIMEEXTENSION (store_index_url);
        """.trimIndent()
}
