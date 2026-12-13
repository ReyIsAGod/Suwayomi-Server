package suwayomi.tachidesk.anime.impl.extension

import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.statements.BatchUpdateStatement
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.statements.toExecutable
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import suwayomi.tachidesk.anime.model.table.AnimeExtensionTable
import suwayomi.tachidesk.manga.model.dataclass.ExtensionInfo

/**
 * Store-sync for anime extensions (F4): mirrors the manga
 * `ExtensionsList.updateExtensionDatabase` semantics against
 * [AnimeExtensionTable] so mirrored anime repos register their APKs
 * server-side without ever touching the manga registry.
 */
object AnimeExtensionSync {
    fun syncFromStore(found: List<ExtensionInfo>) {
        if (found.isEmpty()) return
        transaction {
            val unique =
                found.groupBy { it.pkgName }.mapValues { (_, exts) -> exts.maxBy { it.versionCode } }.values
            val existingRows =
                AnimeExtensionTable.selectAll().toList().associateBy { it[AnimeExtensionTable.pkgName] }

            val toUpdate = unique.mapNotNull { info -> existingRows[info.pkgName]?.let { info to it } }
            val toInsert = unique.filter { it.pkgName !in existingRows }

            if (toUpdate.isNotEmpty()) {
                val (installed, notInstalled) = toUpdate.partition { it.second[AnimeExtensionTable.isInstalled] }
                if (installed.isNotEmpty()) {
                    BatchUpdateStatement(AnimeExtensionTable)
                        .apply {
                            installed.forEach { (info, row) ->
                                addBatch(EntityID(row[AnimeExtensionTable.id].value, AnimeExtensionTable))
                                this[AnimeExtensionTable.storeIndexUrl] = info.storeIndexUrl
                                this[AnimeExtensionTable.apkUrl] = info.apkUrl
                                this[AnimeExtensionTable.iconUrl] = info.iconUrl
                                this[AnimeExtensionTable.hasUpdate] = false
                                this[AnimeExtensionTable.isObsolete] = row[AnimeExtensionTable.isObsolete]
                                if (row[AnimeExtensionTable.isObsolete] &&
                                    info.versionCode >= row[AnimeExtensionTable.versionCode]
                                ) {
                                    this[AnimeExtensionTable.isObsolete] = false
                                }
                                when {
                                    info.versionCode > row[AnimeExtensionTable.versionCode] ->
                                        this[AnimeExtensionTable.hasUpdate] = true

                                    info.versionCode < row[AnimeExtensionTable.versionCode] ->
                                        this[AnimeExtensionTable.isObsolete] = true
                                }
                            }
                        }.toExecutable()
                        .execute(this@transaction)
                }
                if (notInstalled.isNotEmpty()) {
                    BatchUpdateStatement(AnimeExtensionTable)
                        .apply {
                            notInstalled.forEach { (info, row) ->
                                addBatch(EntityID(row[AnimeExtensionTable.id].value, AnimeExtensionTable))
                                this[AnimeExtensionTable.storeIndexUrl] = info.storeIndexUrl
                                this[AnimeExtensionTable.apkUrl] = info.apkUrl
                                this[AnimeExtensionTable.iconUrl] = info.iconUrl
                                this[AnimeExtensionTable.name] = info.name
                                this[AnimeExtensionTable.extensionLib] = info.extensionLib
                                this[AnimeExtensionTable.versionName] = info.versionName
                                this[AnimeExtensionTable.versionCode] = info.versionCode
                                this[AnimeExtensionTable.lang] = info.lang
                                this[AnimeExtensionTable.contentWarning] = info.contentWarning.ordinal
                            }
                        }.toExecutable()
                        .execute(this@transaction)
                }
            }

            if (toInsert.isNotEmpty()) {
                AnimeExtensionTable.batchInsert(toInsert) { info ->
                    this[AnimeExtensionTable.storeIndexUrl] = info.storeIndexUrl
                    this[AnimeExtensionTable.name] = info.name
                    this[AnimeExtensionTable.pkgName] = info.pkgName
                    this[AnimeExtensionTable.extensionLib] = info.extensionLib
                    this[AnimeExtensionTable.versionName] = info.versionName
                    this[AnimeExtensionTable.versionCode] = info.versionCode
                    this[AnimeExtensionTable.lang] = info.lang
                    this[AnimeExtensionTable.contentWarning] = info.contentWarning.ordinal
                    this[AnimeExtensionTable.apkUrl] = info.apkUrl
                    this[AnimeExtensionTable.iconUrl] = info.iconUrl
                }
            }

            val vanished =
                existingRows.values.filter {
                    it[AnimeExtensionTable.storeIndexUrl] != null &&
                        unique.none { u -> u.pkgName == it[AnimeExtensionTable.pkgName] }
                }
            val obsoletePkgs =
                vanished.filter { it[AnimeExtensionTable.isInstalled] }.map { it[AnimeExtensionTable.pkgName] }
            if (obsoletePkgs.isNotEmpty()) {
                AnimeExtensionTable.update({ AnimeExtensionTable.pkgName inList obsoletePkgs }) {
                    it[isObsolete] = true
                }
            }
            val deletePkgs =
                vanished.filter { !it[AnimeExtensionTable.isInstalled] }.map { it[AnimeExtensionTable.pkgName] }
            if (deletePkgs.isNotEmpty()) {
                AnimeExtensionTable.deleteWhere { AnimeExtensionTable.pkgName inList deletePkgs }
            }
        }
    }
}
