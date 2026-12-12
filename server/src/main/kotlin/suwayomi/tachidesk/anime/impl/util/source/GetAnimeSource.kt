package suwayomi.tachidesk.anime.impl.util.source

import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.AnimeSourceFactory
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import suwayomi.tachidesk.anime.model.table.AnimeExtensionTable
import suwayomi.tachidesk.anime.model.table.AnimeSourceTable
import suwayomi.tachidesk.manga.impl.util.PackageTools.loadExtensionSources
import suwayomi.tachidesk.server.ApplicationDirs
import uy.kohesive.injekt.injectLazy
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.Path
import kotlin.io.path.div

object GetAnimeSource {
    private val logger = KotlinLogging.logger {}

    private val sourceCache = ConcurrentHashMap<Long, AnimeSource>()
    private val applicationDirs: ApplicationDirs by injectLazy()

    private suspend fun getSource(sourceId: Long): AnimeSource? {
        sourceCache[sourceId]?.let { return it }

        val sourceRecord =
            transaction {
                AnimeSourceTable.selectAll().where { AnimeSourceTable.id eq sourceId }.firstOrNull()
            } ?: return null

        val extensionRecord =
            transaction {
                AnimeExtensionTable.selectAll().where { AnimeExtensionTable.id eq sourceRecord[AnimeSourceTable.extension] }.first()
            }

        val apkName = extensionRecord[AnimeExtensionTable.apkName] ?: throw NullPointerException("Missing apkName")
        val className = extensionRecord[AnimeExtensionTable.classFQName]
        val jarName = apkName.substringBefore(".apk") + ".jar"
        val jarPath = Path(applicationDirs.extensionsRoot) / jarName

        when (val instance = loadExtensionSources(jarPath, className)) {
            is AnimeSource -> listOf(instance)
            is AnimeSourceFactory -> instance.createSources()
            else -> throw Exception("Unknown anime source class type! ${instance.javaClass}")
        }.forEach { sourceCache[it.id] = it }

        return sourceCache[sourceId]!!
    }

    suspend fun getSourceOrNull(sourceId: Long): AnimeSource? =
        try {
            getSource(sourceId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Broken extension bytecode (NoClassDefFoundError, VerifyError)
            // must fail only this source, not poison every resolver that
            // touches the cache or the source list.
            logger.warn(e) { "getAnimeSource($sourceId) failed" }
            null
        }

    suspend fun getSourceOrStub(sourceId: Long): AnimeSource = getSourceOrNull(sourceId) ?: StubAnimeSource(sourceId)

    fun registerSource(sourcePair: Pair<Long, AnimeSource>) {
        sourceCache += sourcePair
    }

    fun unregisterSource(sourceId: Long) {
        sourceCache.remove(sourceId)
    }

    fun unregisterAllSources() {
        (sourceCache - 0L).forEach { (id, _) -> sourceCache.remove(id) }
    }
}
