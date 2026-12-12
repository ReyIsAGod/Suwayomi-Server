package suwayomi.tachidesk.anime.impl

import eu.kanade.tachiyomi.network.NetworkHelper
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import suwayomi.tachidesk.anime.model.table.AnimeTable
import suwayomi.tachidesk.manga.impl.util.network.await
import suwayomi.tachidesk.server.ApplicationDirs
import uy.kohesive.injekt.injectLazy
import java.io.File
import java.io.InputStream
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.div

object AnimeThumbnail {
    private val applicationDirs: ApplicationDirs by injectLazy()
    private val network: NetworkHelper by injectLazy()

    suspend fun getAnimeThumbnail(animeId: Int): Pair<InputStream, String> {
        val thumbUrl =
            transaction {
                AnimeTable
                    .selectAll()
                    .where { AnimeTable.id eq animeId }
                    .firstOrNull()?.let { it[AnimeTable.thumbnailUrl] }
            } ?: throw Exception("Anime $animeId not found")

        val cacheFile: Path = Path(applicationDirs.tempThumbnailCacheRoot) / "anime-$animeId"
        val cached: File? = cacheFile.toFile().takeIf { it.exists() && it.length() > 0 }
        if (cached != null) {
            return cached.inputStream() to "image/jpeg"
        }

        val sanitized = thumbUrl.trim()
        check(sanitized.startsWith("http://") || sanitized.startsWith("https://")) {
            "Anime $animeId has no fetchable thumbnail"
        }
        val response = network.client.newCall(okhttp3.Request.Builder().url(sanitized).build()).await()
        val bytes = response.body.bytes()
        cacheFile.toFile().parentFile?.mkdirs()
        runCatching { cacheFile.toFile().writeBytes(bytes) }
        val contentType = response.header("Content-Type")?.substringBefore(";")?.trim()?.ifBlank { null }
            ?: "image/jpeg"
        return bytes.inputStream() to contentType
    }
}
