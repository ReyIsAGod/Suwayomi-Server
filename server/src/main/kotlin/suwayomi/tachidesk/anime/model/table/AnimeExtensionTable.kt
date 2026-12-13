package suwayomi.tachidesk.anime.model.table

import org.jetbrains.exposed.v1.core.dao.id.IntIdTable

object AnimeExtensionTable : IntIdTable() {
    val apkName = varchar("apk_name", 1024).nullable()
    val storeIndexUrl = varchar("store_index_url", 2048).nullable().index()
    val apkUrl = varchar("apk_url", 2048).nullable()
    val iconUrl = varchar("icon_url", 2048).nullable()
    val name = varchar("name", 128)
    val pkgName = varchar("pkg_name", 128)
    val versionName = varchar("version_name", 16)
    val versionCode = long("version_code")
    val lang = varchar("lang", 32)
    val contentWarning = integer("content_warning").default(0)
    val isInstalled = bool("is_installed").default(false)
    val hasUpdate = bool("has_update").default(false)
    val isObsolete = bool("is_obsolete").default(false)
    val classFQName = varchar("class_name", 1024).default("")
    val signatureHash = varchar("signature_hash", 128).nullable()
    val extensionLib = varchar("extension_lib", 16).nullable()
}
