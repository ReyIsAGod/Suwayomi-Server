package suwayomi.tachidesk.anime.impl.extension

import android.content.pm.PackageInfo
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.AnimeSourceFactory
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.statements.BatchUpdateStatement
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.statements.toExecutable
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.jdbc.upsert
import suwayomi.tachidesk.anime.impl.util.source.GetAnimeSource
import suwayomi.tachidesk.anime.model.table.AnimeExtensionTable
import suwayomi.tachidesk.anime.model.table.AnimeSourceTable
import suwayomi.tachidesk.manga.impl.util.PackageTools
import suwayomi.tachidesk.manga.impl.util.PackageTools.dex2jar
import suwayomi.tachidesk.manga.impl.util.PackageTools.getPackageInfo
import suwayomi.tachidesk.manga.impl.util.PackageTools.getSignatureHash
import suwayomi.tachidesk.manga.impl.util.network.await
import suwayomi.tachidesk.server.ApplicationDirs
import suwayomi.tachidesk.server.database.dbSuspendTransaction
import suwayomi.tachidesk.server.database.dbTransaction
import uy.kohesive.injekt.injectLazy
import java.io.File
import java.io.InputStream
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.absolutePathString
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.deleteIfExists
import kotlin.io.path.div
import kotlin.io.path.inputStream
import kotlin.io.path.isSameFileAs
import kotlin.io.path.name
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.outputStream

object AnimeExtension {
    private val logger = KotlinLogging.logger {}
    private val applicationDirs: ApplicationDirs by injectLazy()

    const val METADATA_ANIME_SOURCE_CLASS = "tachiyomi.animeextension.class"
    const val METADATA_ANIME_SOURCE_FACTORY = "tachiyomi.animeextension.factory"
    const val METADATA_ANIME_NSFW = "tachiyomi.animeextension.nsfw"
    const val METADATA_NAME = "tachiyomix.name"
    const val METADATA_EXTENSION_LIB = "tachiyomix.extensionLib"
    const val METADATA_CONTENT_WARNING = "tachiyomix.contentWarning"

    val SUPPORTED_ANIME_LIB_VERSIONS = setOf(14.0, 16.0)

    fun isAnimeExtensionPackage(pkgName: String): Boolean = pkgName.contains(".animeextension.")

    private fun getJarPath(apkName: String): Path {
        val fileNameWithoutType = apkName.substringBeforeLast(".")
        return Path(applicationDirs.extensionsRoot) / "$fileNameWithoutType.jar"
    }

    private fun getJarPathForPkgName(pkgName: String): Path {
        val extension =
            dbTransaction {
                AnimeExtensionTable.selectAll().where { AnimeExtensionTable.pkgName eq pkgName }.first()
            }
        val apkName = extension[AnimeExtensionTable.apkName]
            ?: throw NullPointerException("Missing $pkgName apkName")
        return getJarPath(apkName)
    }

    private fun copyToExtensionsRoot(inputStream: InputStream, extensionName: String): Path {
        val rootPath = Path(applicationDirs.tempRoot) / "extensions"
        val downloadedFile = rootPath.resolve(extensionName).normalize()
        check(downloadedFile.startsWith(rootPath) && downloadedFile.parent == rootPath) {
            "File '$extensionName' is not a valid extension file"
        }
        downloadedFile.createParentDirectories()
        downloadedFile.outputStream().buffered().use { out ->
            inputStream.use { it.copyTo(out) }
        }
        return downloadedFile
    }

    /** Install (or update) an anime extension APK file already on disk. */
    fun installExtensionFile(apkFile: Path, isUpdate: Boolean = false): String {
        val packageInfo = getPackageInfo(apkFile)
        return installPackage(apkFile, packageInfo, isUpdate)
    }

    /** Install (or update) an anime extension from an uploaded stream. */
    fun installExternalExtension(inputStream: InputStream, extensionName: String): String {
        check(extensionName.endsWith(".apk")) { "Anime extension must be an .apk file" }
        val apk = copyToExtensionsRoot(inputStream, extensionName)
        return installExtensionFile(apk, isUpdate = false)
    }

    private fun apkNameWithVersion(file: Path, versionName: String): String {
        val apkNameWithVersion = file.nameWithoutExtension + "-v${versionName}" + ".apk"
        return if (file.name.contains(versionName)) {
            file.name.substringBeforeLast(".") + ".apk"
        } else {
            apkNameWithVersion
        }
    }

    private fun installPackage(apkFile: Path, packageInfo: PackageInfo, isUpdate: Boolean): String {
        val pkgName = packageInfo.packageName
        val versionName = packageInfo.versionName
        val metaData = packageInfo.applicationInfo.metaData

        check(isAnimeExtensionPackage(pkgName)) {
            "Not an anime extension package (missing .animeextension.): $pkgName"
        }

        val sourceClass = metaData?.getString(METADATA_ANIME_SOURCE_CLASS)
            ?: metaData?.getString(METADATA_ANIME_SOURCE_FACTORY)
            ?: throw Exception("Anime extension $pkgName declares no tachiyomi.animeextension.class/factory")

        val libVersionRaw = metaData?.getString(METADATA_EXTENSION_LIB)?.takeUnless { it == "0" }
            ?: versionName.substringBeforeLast('.')
        val libVersion = libVersionRaw.toDoubleOrNull()
            ?: throw Exception("Unsupported anime extension generation '$libVersionRaw' for $pkgName (only lib 14 and 16 are supported)")
        if (libVersion !in SUPPORTED_ANIME_LIB_VERSIONS) {
            throw Exception(
                "Unsupported anime extension generation $libVersion for $pkgName; " +
                    "this server supports extensions-lib 14 and 16 only"
            )
        }

        val signatureHash = getSignatureHash(packageInfo)
        val existing =
            dbTransaction {
                AnimeExtensionTable
                    .selectAll()
                    .where { AnimeExtensionTable.pkgName eq pkgName }
                    .firstOrNull()
            }
        if (existing != null && existing[AnimeExtensionTable.isInstalled] && !isUpdate) {
            apkFile.deleteIfExists()
            throw Exception("Anime extension \"$pkgName (v$versionName)\" already installed")
        }
        if (existing != null && signatureHash != null && existing[AnimeExtensionTable.signatureHash] != null &&
            existing[AnimeExtensionTable.signatureHash] != signatureHash
        ) {
            apkFile.deleteIfExists()
            throw Exception("Anime extension $pkgName signature changed; refusing update")
        }

        var contentWarning = metaData?.getInt(METADATA_CONTENT_WARNING) ?: 0
        if (contentWarning == 0) {
            contentWarning = metaData?.getString(METADATA_CONTENT_WARNING)?.toIntOrNull()
                ?: metaData?.getString(METADATA_ANIME_NSFW)?.toIntOrNull() ?: 0
        }

        val className = if (sourceClass.trim().startsWith(".")) pkgName + sourceClass.trim() else sourceClass.trim()
        val extensionName = metaData?.getString(METADATA_NAME)
            ?: packageInfo.applicationInfo.nonLocalizedLabel?.toString()?.substringAfter("Aniyomi: ")
            ?: throw Exception("Could not resolve anime extension name for $pkgName")

        val extensionsRoot = Path(applicationDirs.extensionsRoot)
        extensionsRoot.createDirectories()
        val apkName = apkNameWithVersion(apkFile, versionName)
        val jarFile = extensionsRoot / (apkName.substringBeforeLast(".") + ".jar")

        val oldJarFile =
            try {
                getJarPathForPkgName(pkgName)
            } catch (_: Exception) {
                null
            }
        val isSameFile = oldJarFile != null && jarFile.toAbsolutePath() == oldJarFile.toAbsolutePath()
        check(!isSameFile) { "Anime extension can't be updated to the same version. Reinstall instead" }

        // Windows: a cached jar URLClassLoader holds the jar open, so
        // replacing/deleting it fails with a sharing violation (hit when
        // reinstalling AnimeKai with the same versioned jar name). Mirror
        // the manga installer's unload: drop registered sources and close
        // the classloader before touching the file.
        if (existing != null && existing[AnimeExtensionTable.isInstalled]) {
            unloadInstalledJar(pkgName)
        } else {
            PackageTools.jarLoaderMap.remove(jarFile.absolutePathString())?.close()
        }
        jarFile.deleteIfExists()
        dex2jar(apkFile, jarFile)
        apkFile.deleteIfExists()

        registerSources(
            jarFile = jarFile,
            className = className,
            extensionName = extensionName,
            extensionLibVersion = libVersionRaw,
            apkName = apkName,
            pkgName = pkgName,
            versionName = versionName,
            versionCode = packageInfo.versionCode.toLong(),
            contentWarning = contentWarning,
            signatureHash = signatureHash,
        )
        return pkgName
    }

    private fun registerSources(
        jarFile: Path,
        className: String,
        extensionName: String,
        extensionLibVersion: String,
        apkName: String,
        pkgName: String,
        versionName: String,
        versionCode: Long,
        contentWarning: Int,
        signatureHash: String?,
    ) {
        val instance = kotlinx.coroutines.runBlocking {
            PackageTools.loadExtensionSources(jarFile, className)
        }
        val sources: List<AnimeSource> =
            when (instance) {
                is AnimeSource -> listOf(instance)
                is AnimeSourceFactory -> instance.createSources()
                else -> throw RuntimeException("Unknown anime source class type! ${instance.javaClass}")
            }

        sources.forEach { GetAnimeSource.registerSource(it.id to it) }

        val langs = (sources.mapNotNull { (it as? eu.kanade.tachiyomi.animesource.AnimeCatalogueSource)?.lang }
            .ifEmpty { sources.map { "" } }).toSet()
        val extensionLang =
            when (langs.size) {
                0 -> ""
                1 -> langs.first()
                else -> "all"
            }

        dbTransaction {
            AnimeExtensionTable.upsert(keys = arrayOf(AnimeExtensionTable.pkgName)) {
                it[this.apkName] = apkName
                it[name] = extensionName
                it[this.pkgName] = pkgName
                it[this.versionName] = versionName
                it[this.versionCode] = versionCode
                it[extensionLib] = extensionLibVersion
                it[lang] = extensionLang
                it[this.contentWarning] = contentWarning
                it[this.isInstalled] = true
                it[this.hasUpdate] = false
                it[this.classFQName] = className
                it[this.signatureHash] = signatureHash
                // store columns are owned by ExtensionsList sync; preserve them
                // (only backfill when currently null so installs never erase them)
                val existingStore =
                    AnimeExtensionTable
                        .selectAll()
                        .where { AnimeExtensionTable.pkgName eq pkgName }
                        .firstOrNull()
                if (existingStore != null) {
                    it[this.storeIndexUrl] = existingStore[AnimeExtensionTable.storeIndexUrl]
                    it[this.apkUrl] = existingStore[AnimeExtensionTable.apkUrl]
                    it[this.iconUrl] = existingStore[AnimeExtensionTable.iconUrl]
                }
            }

            val extensionId =
                AnimeExtensionTable
                    .selectAll()
                    .where { AnimeExtensionTable.pkgName eq pkgName }
                    .first()[AnimeExtensionTable.id].value

            val dbSourceIds =
                AnimeSourceTable
                    .selectAll()
                    .where { AnimeSourceTable.extension eq extensionId }
                    .map { it[AnimeSourceTable.id].value }
            val newSourceIds = sources.map { it.id }.toSet()
            val (toUpdate, toDelete) = dbSourceIds.partition { it in newSourceIds }
            val toInsert = sources.filterNot { toUpdate.contains(it.id) }

            AnimeSourceTable.deleteWhere { AnimeSourceTable.id inList toDelete }
            toDelete.forEach { GetAnimeSource.unregisterSource(it) }

            AnimeSourceTable.batchInsert(toInsert) {
                this[AnimeSourceTable.id] = it.id
                this[AnimeSourceTable.name] = it.name
                this[AnimeSourceTable.lang] = (it as? eu.kanade.tachiyomi.animesource.AnimeCatalogueSource)?.lang ?: ""
                this[AnimeSourceTable.extension] = extensionId
                this[AnimeSourceTable.contentWarning] = contentWarning
            }

            if (toUpdate.isNotEmpty()) {
                BatchUpdateStatement(AnimeSourceTable)
                    .apply {
                        toUpdate.forEach { sourceId ->
                            addBatch(EntityID(sourceId, AnimeSourceTable))
                            val source = sources.first { it.id == sourceId }
                            this[AnimeSourceTable.name] = source.name
                            this[AnimeSourceTable.lang] =
                                (source as? eu.kanade.tachiyomi.animesource.AnimeCatalogueSource)?.lang ?: ""
                            this[AnimeSourceTable.extension] = extensionId
                            this[AnimeSourceTable.contentWarning] = contentWarning
                        }
                    }.toExecutable()
                    .execute(this@dbTransaction)
            }
        }
    }

    /**
     * Download the APK recorded for [pkgName] (from the last store fetch)
     * and install/update through the anime loader. This is the server-side
     * half of TachiPi's `updateExtension` routing (F4): the server is the
     * source of truth, TachiPi only records success.
     */
    suspend fun installExtensionByPkg(pkgName: String, isUpdate: Boolean = false): String {
        val apkUrl =
            dbTransaction {
                AnimeExtensionTable
                    .selectAll()
                    .where { AnimeExtensionTable.pkgName eq pkgName }
                    .firstOrNull()
                    ?.let { it[AnimeExtensionTable.apkUrl] }
            } ?: throw NullPointerException("Could not find anime extension for $pkgName")

        val network: eu.kanade.tachiyomi.network.NetworkHelper by injectLazy()
        val fileName = apkUrl.substringAfterLast('/').substringBefore('?').ifBlank { "$pkgName.apk" }
        val savePath = Path(applicationDirs.tempRoot) / "extensions" / fileName
        savePath.createParentDirectories()
        val response =
            network.client
                .newCall(eu.kanade.tachiyomi.network.GET(apkUrl, cache = okhttp3.CacheControl.FORCE_NETWORK))
                .await()
        response.body.byteStream().use { input ->
            savePath.outputStream().buffered().use { out -> input.copyTo(out) }
        }
        return installExtensionFile(savePath, isUpdate = isUpdate)
    }

    /** Update = reinstall the recorded APK with update semantics. */
    suspend fun updateExtension(pkgName: String): String = installExtensionByPkg(pkgName, isUpdate = true)

    /**
     * Drop this installed extension's registered sources and close its
     * cached jar classloader (releasing the Windows file lock on the jar).
     * Mirrors the manga installer's `unload`.
     */
    private fun unloadInstalledJar(pkgName: String) {
        val (jarPath, sourceIds) =
            dbTransaction {
                val record =
                    AnimeExtensionTable
                        .selectAll()
                        .where { AnimeExtensionTable.pkgName eq pkgName }
                        .firstOrNull()
                val extensionId = record?.get(AnimeExtensionTable.id)?.value
                val ids =
                    if (extensionId != null) {
                        AnimeSourceTable
                            .selectAll()
                            .where { AnimeSourceTable.extension eq extensionId }
                            .map { it[AnimeSourceTable.id].value }
                    } else {
                        emptyList()
                    }
                val jar =
                    try {
                        if (record != null) getJarPathForPkgName(pkgName) else null
                    } catch (_: Exception) {
                        null
                    }
                jar to ids
            }
        sourceIds.forEach { GetAnimeSource.unregisterSource(it) }
        jarPath?.let { PackageTools.jarLoaderMap.remove(it.absolutePathString())?.close() }
    }

    fun uninstallExtension(pkgName: String) {
        val jarPath =
            dbTransaction {
                val record =
                    AnimeExtensionTable.selectAll().where { AnimeExtensionTable.pkgName eq pkgName }.firstOrNull()
                        ?: throw Exception("Anime extension $pkgName not found")
                val extensionId = record[AnimeExtensionTable.id].value
                // Capture before apkName is nulled below.
                val jar =
                    try {
                        getJarPathForPkgName(pkgName)
                    } catch (_: Exception) {
                        null
                    }

                AnimeSourceTable.deleteWhere { AnimeSourceTable.extension eq extensionId }
                AnimeExtensionTable.update({ AnimeExtensionTable.pkgName eq pkgName }) {
                    it[isInstalled] = false
                    it[hasUpdate] = false
                    it[apkName] = null
                }
                jar
            }
        // Close the classloader before deleting the jar (Windows lock).
        unloadInstalledJar(pkgName)
        try {
            jarPath?.deleteIfExists()
        } catch (_: Exception) {
            // jar already gone
        }
    }
}

