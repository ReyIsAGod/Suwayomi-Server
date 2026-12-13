package suwayomi.tachidesk.graphql.mutations

import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SAnimeImpl
import eu.kanade.tachiyomi.animesource.model.SEpisodeImpl
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.suspendTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import suwayomi.tachidesk.anime.impl.AnimeList.insertOrUpdate
import suwayomi.tachidesk.anime.impl.AnimeList.insertOrUpdateEpisodes
import suwayomi.tachidesk.anime.impl.util.source.GetAnimeSource
import suwayomi.tachidesk.anime.model.table.AnimeTable
import suwayomi.tachidesk.anime.model.table.EpisodeTable
import suwayomi.tachidesk.graphql.directives.RequireAuth
import suwayomi.tachidesk.graphql.types.AnimeType
import suwayomi.tachidesk.graphql.types.EpisodeType
import suwayomi.tachidesk.graphql.types.HosterType
import suwayomi.tachidesk.graphql.types.VideoType
import suwayomi.tachidesk.server.JavalinSetup.future
import java.util.concurrent.CompletableFuture

class AnimeMutation {
    enum class FetchSourceAnimeType {
        SEARCH,
        POPULAR,
        LATEST,
    }

    data class FetchSourceAnimeInput(
        val clientMutationId: String? = null,
        val source: Long,
        val type: FetchSourceAnimeType,
        val page: Int,
        val query: String? = null,
    )

    data class FetchSourceAnimePayload(
        val clientMutationId: String?,
        val animes: List<AnimeType>,
        val hasNextPage: Boolean,
    )

    @RequireAuth
    fun fetchSourceAnime(input: FetchSourceAnimeInput): CompletableFuture<FetchSourceAnimePayload?> {
        val (clientMutationId, sourceId, type, page, query) = input
        return future {
            val source = GetAnimeSource.getSourceOrNull(sourceId)
                ?: throw Exception("Anime source $sourceId not found")
            val catalogue = source as? eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
                ?: throw Exception("Anime source $sourceId is not a catalogue source")
            val animesPage =
                when (type) {
                    FetchSourceAnimeType.SEARCH -> catalogue.getSearchAnime(page, query.orEmpty(), catalogue.getFilterList())
                    FetchSourceAnimeType.POPULAR -> catalogue.getPopularAnime(page)
                    FetchSourceAnimeType.LATEST -> {
                        if (!catalogue.supportsLatest) throw Exception("Source does not support latest")
                        catalogue.getLatestUpdates(page)
                    }
                }
            val animeIds = animesPage.insertOrUpdate(sourceId)
            val animes =
                transaction {
                    AnimeTable
                        .selectAll()
                        .where { AnimeTable.id inList animeIds }
                        .map { AnimeType(it) }
                }.sortedBy { animeIds.indexOf(it.id) }
            FetchSourceAnimePayload(clientMutationId, animes, animesPage.hasNextPage)
        }
    }

    data class FetchAnimeAndEpisodesInput(
        val clientMutationId: String? = null,
        val id: Int,
        val fetchAnime: Boolean,
        val fetchEpisodes: Boolean,
    )

    data class FetchAnimeAndEpisodesPayload(
        val clientMutationId: String?,
        val anime: AnimeType?,
        val episodes: List<EpisodeType>,
    )

    @RequireAuth
    fun fetchAnimeAndEpisodes(input: FetchAnimeAndEpisodesInput): CompletableFuture<FetchAnimeAndEpisodesPayload?> {
        val (clientMutationId, animeId, fetchAnimeFlag, fetchEpisodesFlag) = input
        return future {
            val row =
                transaction {
                    AnimeTable.selectAll().where { AnimeTable.id eq animeId }.firstOrNull()
                        ?: throw Exception("Anime $animeId not found")
                }
            val sourceId = row[AnimeTable.sourceReference]
            val source = GetAnimeSource.getSourceOrNull(sourceId)
                ?: throw Exception("Anime source $sourceId not found")
            var animeType: AnimeType? = null
            var episodes: List<EpisodeType> = emptyList()
            if (fetchAnimeFlag) {
                val sAnime =
                    SAnimeImpl().apply {
                        url = row[AnimeTable.url]
                        title = row[AnimeTable.title]
                        artist = row[AnimeTable.artist]
                        author = row[AnimeTable.author]
                        description = row[AnimeTable.description]
                        genre = row[AnimeTable.genre]
                        status = row[AnimeTable.status]
                        thumbnail_url = row[AnimeTable.thumbnailUrl]
                        background_url = row[AnimeTable.backgroundUrl]
                        season_number = row[AnimeTable.seasonNumber]
                        initialized = row[AnimeTable.initialized]
                    }
                val details = source.getAnimeDetails(sAnime)
                // Some lib-14 sources' animeDetailsParse returns a FRESH
                // SAnimeImpl without setting `url` (Aniyomi reuses the
                // passed-in instance, so it never noticed). insertOrUpdate
                // keys rows by url and crashes on the uninitialized lateinit
                // — copy the stored row's url (and title when unset/blank)
                // onto the result so the row updates in place.
                runCatching { details.url }.getOrNull() ?: run { details.url = sAnime.url }
                runCatching { details.title }.getOrNull().takeIf { !it.isNullOrBlank() }
                    ?: run { details.title = sAnime.title }
                eu.kanade.tachiyomi.animesource.model.AnimesPage(listOf(details), false).insertOrUpdate(sourceId)
                animeType =
                    AnimeType(
                        transaction { AnimeTable.selectAll().where { AnimeTable.id eq animeId }.first() }
                    )
            }
            if (fetchEpisodesFlag) {
                val sAnime =
                    SAnimeImpl().apply {
                        url = row[AnimeTable.url]
                        title = row[AnimeTable.title]
                        initialized = true
                    }
                source.getEpisodeList(sAnime).insertOrUpdateEpisodes(animeId)
                episodes =
                    transaction {
                        EpisodeTable
                            .selectAll()
                            .where { EpisodeTable.anime eq animeId }
                            .map { EpisodeType(it) }
                            .sortedBy { it.sourceOrder }
                    }
            }
            FetchAnimeAndEpisodesPayload(clientMutationId, animeType, episodes)
        }
    }

    data class FetchEpisodeHostersInput(
        val clientMutationId: String? = null,
        val episodeId: Int,
    )

    data class FetchEpisodeHostersPayload(
        val clientMutationId: String?,
        val hosters: List<HosterType>,
    )

    @RequireAuth
    fun fetchEpisodeHosters(input: FetchEpisodeHostersInput): CompletableFuture<FetchEpisodeHostersPayload?> {
        val (clientMutationId, episodeId) = input
        return future {
            val (episodeRow, animeRow) =
                suspendTransaction {
                    val ep =
                        EpisodeTable.selectAll().where { EpisodeTable.id eq episodeId }.firstOrNull()
                            ?: throw Exception("Episode $episodeId not found")
                    val anime =
                        AnimeTable
                            .selectAll()
                            .where { AnimeTable.id eq ep[EpisodeTable.anime].value }
                            .firstOrNull() ?: throw Exception("Anime for episode $episodeId not found")
                    ep to anime
                }
            val sourceId = animeRow[AnimeTable.sourceReference]
            val source = GetAnimeSource.getSourceOrNull(sourceId)
                ?: throw Exception("Anime source $sourceId not found")
            val episode =
                SEpisodeImpl().apply {
                    url = episodeRow[EpisodeTable.url]
                    name = episodeRow[EpisodeTable.name]
                    date_upload = episodeRow[EpisodeTable.dateUpload]
                    episode_number = episodeRow[EpisodeTable.episodeNumber]
                    fillermark = episodeRow[EpisodeTable.filler]
                    scanlator = episodeRow[EpisodeTable.scanlator]
                    summary = episodeRow[EpisodeTable.summary]
                    preview_url = episodeRow[EpisodeTable.previewUrl]
                }
            FetchEpisodeHostersPayload(clientMutationId, source.getHosterList(episode).map { HosterType(it) })
        }
    }

    data class FetchHosterVideosInput(
        val clientMutationId: String? = null,
        val source: Long,
        val hosterUrl: String,
        val internalData: String,
    )

    data class FetchHosterVideosPayload(
        val clientMutationId: String?,
        val videos: List<VideoType>,
    )

    @RequireAuth
    fun fetchHosterVideos(input: FetchHosterVideosInput): CompletableFuture<FetchHosterVideosPayload?> {
        val (clientMutationId, sourceId, hosterUrl, internalData) = input
        return future {
            if (hosterUrl.startsWith("http://localhost:") || hosterUrl.startsWith("http://127.0.0.1:")) {
                throw Exception(
                    "This source needs the extension's local HttpServer (localhost proxy), which is not supported in v1; the stream is unplayable through this server"
                )
            }
            val source = GetAnimeSource.getSourceOrNull(sourceId)
                ?: throw Exception("Anime source $sourceId not found")
            val hoster = Hoster(hosterUrl = hosterUrl, internalData = internalData)
            val videos = source.getVideoList(hoster)
            val httpSource = source as? AnimeHttpSource
            val resolved =
                if (httpSource != null) {
                    videos.mapNotNull { video -> runCatching { httpSource.resolveVideo(video) }.getOrNull() ?: video }
                } else {
                    videos
                }
            FetchHosterVideosPayload(clientMutationId, resolved.map { VideoType(it) })
        }
    }
}
