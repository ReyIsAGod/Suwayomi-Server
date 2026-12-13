package suwayomi.tachidesk.anime.impl

import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.SEpisode
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.statements.BatchUpdateStatement
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.statements.toExecutable
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import suwayomi.tachidesk.anime.model.table.AnimeTable
import suwayomi.tachidesk.anime.model.table.EpisodeTable
import java.time.Instant

object AnimeList {
    fun proxyThumbnailUrl(animeId: Int): String = "/api/v1/anime/$animeId/thumbnail"

    fun AnimesPage.insertOrUpdate(sourceId: Long): List<Int> =
        transaction {
            // Some lib-14 sources return SAnimeImpls whose lateinit `url`
            // was never set (Aniyomi reuses the passed instance, so it never
            // noticed). Reading `it.url` below would crash the whole fetch —
            // normalize uninitialized/blank urls to "" so such rows insert
            // under the empty key instead of failing every details/episode load.
            val animes =
                animes.map { a ->
                    a.apply {
                        if (runCatching { url }.getOrNull().isNullOrBlank()) {
                            // Only overwrite a truly unset lateinit; a set-but-blank url stays as-is.
                            if (runCatching { url }.isFailure) url = ""
                        }
                    }
                }
            val existingUrlsToId =
                AnimeTable
                    .selectAll()
                    .where {
                        (AnimeTable.sourceReference eq sourceId) and (AnimeTable.url inList animes.map { it.url })
                    }.associateBy { it[AnimeTable.url] }
            val existingUrls = existingUrlsToId.keys
            val now = Instant.now().epochSecond

            val insertedUrlsToId =
                AnimeTable
                    .batchInsert(animes.filter { it.url !in existingUrls }) {
                        this[AnimeTable.url] = it.url
                        this[AnimeTable.title] = it.title
                        this[AnimeTable.artist] = it.artist
                        this[AnimeTable.author] = it.author
                        this[AnimeTable.description] = it.description
                        this[AnimeTable.genre] = it.genre
                        this[AnimeTable.status] = it.status
                        this[AnimeTable.seasonNumber] = it.season_number
                        this[AnimeTable.thumbnailUrl] = it.thumbnail_url
                        this[AnimeTable.backgroundUrl] = it.background_url
                        this[AnimeTable.sourceReference] = sourceId
                        this[AnimeTable.lastFetchedAt] = now
                    }.associate { it[AnimeTable.url] to it[AnimeTable.id].value }

            val toUpdate = animes.mapNotNull { sAnime -> existingUrlsToId[sAnime.url]?.let { sAnime to it } }
            if (toUpdate.isNotEmpty()) {
                BatchUpdateStatement(AnimeTable)
                    .apply {
                        toUpdate.forEach { (sAnime, row) ->
                            addBatch(EntityID(row[AnimeTable.id].value, AnimeTable))
                            this[AnimeTable.title] = sAnime.title
                            this[AnimeTable.artist] = sAnime.artist ?: row[AnimeTable.artist]
                            this[AnimeTable.author] = sAnime.author ?: row[AnimeTable.author]
                            this[AnimeTable.description] = sAnime.description ?: row[AnimeTable.description]
                            this[AnimeTable.genre] = sAnime.genre ?: row[AnimeTable.genre]
                            this[AnimeTable.status] = sAnime.status
                            this[AnimeTable.seasonNumber] = sAnime.season_number
                            this[AnimeTable.thumbnailUrl] = sAnime.thumbnail_url ?: row[AnimeTable.thumbnailUrl]
                            this[AnimeTable.backgroundUrl] = sAnime.background_url ?: row[AnimeTable.backgroundUrl]
                            this[AnimeTable.lastFetchedAt] = now
                        }
                    }.toExecutable()
                    .execute(this@transaction)
            }

            val urlsToId = existingUrlsToId.mapValues { it.value[AnimeTable.id].value } + insertedUrlsToId
            animes.map { sAnime ->
                urlsToId[sAnime.url] ?: throw Exception("AnimeList.insertOrUpdate($sourceId): failed inserting ${sAnime.url}")
            }
        }

    fun List<SEpisode>.insertOrUpdateEpisodes(animeId: Int): List<Int> =
        transaction {
            // Same lateinit-url hazard as insertOrUpdate: normalize unset
            // episode urls instead of crashing the whole episode list.
            val episodes =
                this@insertOrUpdateEpisodes.map { e ->
                    e.apply {
                        if (runCatching { url }.isFailure) url = ""
                        if (runCatching { name }.isFailure) name = ""
                    }
                }
            val existingUrlsToId =
                EpisodeTable
                    .selectAll()
                    .where {
                        (EpisodeTable.anime eq animeId) and (EpisodeTable.url inList episodes.map { it.url })
                    }.associateBy { it[EpisodeTable.url] }
            val existingUrls = existingUrlsToId.keys
            val now = Instant.now().epochSecond

            val insertedUrlsToId =
                EpisodeTable
                    .batchInsert(episodes.filter { it.url !in existingUrls }) { episode ->
                        this[EpisodeTable.url] = episode.url
                        this[EpisodeTable.name] = episode.name
                        this[EpisodeTable.dateUpload] = episode.date_upload
                        this[EpisodeTable.episodeNumber] = episode.episode_number
                        this[EpisodeTable.filler] = episode.fillermark
                        this[EpisodeTable.scanlator] = episode.scanlator
                        this[EpisodeTable.summary] = episode.summary
                        this[EpisodeTable.previewUrl] = episode.preview_url
                        this[EpisodeTable.sourceOrder] = episodes.indexOf(episode)
                        this[EpisodeTable.fetchedAt] = now
                        this[EpisodeTable.anime] = animeId
                    }.associate { it[EpisodeTable.url] to it[EpisodeTable.id].value }

            val toUpdate = episodes.mapNotNull { ep -> existingUrlsToId[ep.url]?.let { ep to it } }
            if (toUpdate.isNotEmpty()) {
                BatchUpdateStatement(EpisodeTable)
                    .apply {
                        toUpdate.forEach { (episode, row) ->
                            addBatch(EntityID(row[EpisodeTable.id].value, EpisodeTable))
                            this[EpisodeTable.name] = episode.name
                            this[EpisodeTable.dateUpload] = episode.date_upload
                            this[EpisodeTable.episodeNumber] = episode.episode_number
                            this[EpisodeTable.filler] = episode.fillermark
                            this[EpisodeTable.scanlator] = episode.scanlator ?: row[EpisodeTable.scanlator]
                            this[EpisodeTable.summary] = episode.summary ?: row[EpisodeTable.summary]
                            this[EpisodeTable.previewUrl] = episode.preview_url ?: row[EpisodeTable.previewUrl]
                            this[EpisodeTable.sourceOrder] = episodes.indexOf(episode)
                            this[EpisodeTable.fetchedAt] = now
                        }
                    }.toExecutable()
                    .execute(this@transaction)
            }

            val urlsToId = existingUrlsToId.mapValues { it.value[EpisodeTable.id].value } + insertedUrlsToId
            episodes.map { episode ->
                urlsToId[episode.url] ?: throw Exception("AnimeList.insertOrUpdateEpisodes($animeId): failed inserting ${episode.url}")
            }
        }
}
