package suwayomi.tachidesk.anime

import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SAnimeImpl
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.SEpisodeImpl
import eu.kanade.tachiyomi.animesource.model.Video
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import suwayomi.tachidesk.anime.impl.AnimeList.insertOrUpdate
import suwayomi.tachidesk.anime.impl.AnimeList.insertOrUpdateEpisodes
import suwayomi.tachidesk.anime.model.table.AnimeTable
import suwayomi.tachidesk.anime.model.table.EpisodeTable
import suwayomi.tachidesk.graphql.server.GraphQLSchemaProvider
import suwayomi.tachidesk.graphql.types.HosterType
import suwayomi.tachidesk.graphql.types.VideoType
import suwayomi.tachidesk.test.ApplicationTest

class AnimeHostTest : ApplicationTest() {
    private class FakeModernSource : AnimeCatalogueSource {
        override val id: Long = 4242424242L
        override val name: String = "FakeModern"
        override val lang: String = "en"
        override val supportsLatest: Boolean = true

        override fun getFilterList(): AnimeFilterList = AnimeFilterList()

        override suspend fun getPopularAnime(page: Int): AnimesPage =
            AnimesPage(
                listOf(
                    SAnimeImpl().apply {
                        url = "/anime/fake/"
                        title = "Fake Anime"
                        status = SAnime.ONGOING
                        genre = "Action, Drama"
                        season_number = 1.0
                    },
                ),
                false,
            )

        override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage =
            getPopularAnime(page)

        override suspend fun getLatestUpdates(page: Int): AnimesPage = getPopularAnime(page)

        override suspend fun getAnimeDetails(anime: SAnime): SAnime =
            SAnimeImpl().apply {
                url = anime.url
                title = "Fake Anime"
                description = "A fake description"
            }

        override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> =
            listOf(
                SEpisodeImpl().apply {
                    url = "/anime/fake/episode-1"
                    name = "Episode 1"
                    episode_number = 1f
                },
            )

        override suspend fun getSeasonList(anime: SAnime): List<SAnime> = listOf(anime)

        override suspend fun getHosterList(episode: SEpisode): List<Hoster> =
            listOf(Hoster(hosterUrl = "https://embed.example/ep1", hosterName = "VidCloud", lazy = true))

        override suspend fun getVideoList(hoster: Hoster): List<Video> =
            listOf(
                Video(
                    videoUrl = "https://cdn.example/ep1.m3u8",
                    videoTitle = "1080p",
                    resolution = 1080,
                    preferred = true,
                ),
            )
    }

    @Test
    fun graphQLSchemaContainsAnimeTypes() =
        runBlocking {
            val schema = GraphQLSchemaProvider.getSchema()
            val types = schema.typeMap
            listOf(
                "AnimeSourceType",
                "AnimeType",
                "EpisodeType",
                "HosterType",
                "VideoType",
                "TrackType",
                "TimeStampType",
                "FetchSourceAnimeType",
            ).forEach { assertNotNull(types[it], "missing GraphQL type $it") }

            val queryFields = (types["Query"] as graphql.schema.GraphQLObjectType).fieldDefinitions.map { it.name }
            assertTrue(queryFields.contains("animeSources"), "Query.animeSources missing: $queryFields")

            val mutationFields =
                (types["Mutation"] as graphql.schema.GraphQLObjectType).fieldDefinitions.map { it.name }
            listOf("fetchSourceAnime", "fetchAnimeAndEpisodes", "fetchEpisodeHosters", "fetchHosterVideos").forEach {
                assertTrue(mutationFields.contains(it), "Mutation.$it missing: $mutationFields")
            }
            Unit
        }

    @Test
    fun animeTablesInsertAndHosterMapping() =
        runBlocking {
            val sourceId = 987654321L
            val fake = FakeModernSource()
            val page = fake.getPopularAnime(1)
            val animeIds = page.insertOrUpdate(sourceId)
            assertEquals(1, animeIds.size)

            val animeId = animeIds.single()
            val animeCount = transaction { AnimeTable.selectAll().count() }
            assertTrue(animeCount >= 1)

            val episodes = fake.getEpisodeList(page.animes.single())
            val episodeIds = episodes.insertOrUpdateEpisodes(animeId)
            assertEquals(1, episodeIds.size)
            val episodeCount = transaction { EpisodeTable.selectAll().count() }
            assertTrue(episodeCount >= 1)

            val hosters = fake.getHosterList(episodes.single())
            val hosterType = HosterType(hosters.single())
            assertEquals("VidCloud", hosterType.hosterName)
            assertEquals(true, hosterType.lazy)
            assertEquals(null, hosterType.videoList)

            val videos = fake.getVideoList(hosters.single())
            val videoType = VideoType(videos.single())
            assertEquals("https://cdn.example/ep1.m3u8", videoType.videoUrl)
            assertEquals(1080, videoType.resolution)
            Unit
        }

    @Test
    fun realGogoanimeApkInstallsAndResolvesThroughFork() =
        runBlocking {
            val apkPath =
                listOf(
                    System.getenv("TACHIPI_GOGO_APK"),
                    "C:/Users/adith/AppData/Local/Temp/tachipi-p0/gogoanime.apk",
                    "C:/Users/adith/AppData/Local/Temp/tachipi-p0/Gogoanime.apk",
                ).firstNotNullOfOrNull { p ->
                    p?.takeIf { java.io.File(it).exists() }?.let { java.nio.file.Paths.get(it) }
                } ?: run {
                    println("Skipping real-APK gate: pinned Gogoanime APK not found (set TACHIPI_GOGO_APK)")
                    return@runBlocking Unit
                }

            val pkg =
                suwayomi.tachidesk.anime.impl.extension.AnimeExtension.installExtensionFile(
                    apkPath,
                    isUpdate = false,
                )
            assertEquals("eu.kanade.tachiyomi.animeextension.en.gogoanime", pkg)

            val sourcesPayload = suwayomi.tachidesk.graphql.queries.AnimeQuery().animeSources().get()
            val gogo = sourcesPayload.nodes.first { it.pkgName == pkg }
            assertEquals("Gogoanime", gogo.name)

            val mutation = suwayomi.tachidesk.graphql.mutations.AnimeMutation()
            val popular =
                mutation
                    .fetchSourceAnime(
                        suwayomi.tachidesk.graphql.mutations.AnimeMutation.FetchSourceAnimeInput(
                            source = gogo.id,
                            type = suwayomi.tachidesk.graphql.mutations.AnimeMutation.FetchSourceAnimeType.POPULAR,
                            page = 1,
                        ),
                    ).get()!!
            assertTrue(popular.animes.isNotEmpty(), "popular must return animes")
            val firstAnime = popular.animes.first()
            assertTrue(firstAnime.title.isNotBlank())

            val details =
                mutation
                    .fetchAnimeAndEpisodes(
                        suwayomi.tachidesk.graphql.mutations.AnimeMutation.FetchAnimeAndEpisodesInput(
                            id = firstAnime.id,
                            fetchAnime = true,
                            fetchEpisodes = false,
                        ),
                    ).get()!!
            assertNotNull(details.anime)

            val episodesPayload =
                mutation
                    .fetchAnimeAndEpisodes(
                        suwayomi.tachidesk.graphql.mutations.AnimeMutation.FetchAnimeAndEpisodesInput(
                            id = firstAnime.id,
                            fetchAnime = false,
                            fetchEpisodes = true,
                        ),
                    ).get()!!
            assertTrue(episodesPayload.episodes.isNotEmpty(), "episodes must not be empty")
            val firstEpisode = episodesPayload.episodes.first()

            val hosters =
                mutation
                    .fetchEpisodeHosters(
                        suwayomi.tachidesk.graphql.mutations.AnimeMutation.FetchEpisodeHostersInput(
                            episodeId = firstEpisode.id,
                        ),
                    ).get()!!
            assertTrue(hosters.hosters.isNotEmpty(), "hosters must not be empty")

            val firstHoster = hosters.hosters.first()
            val videos =
                firstHoster.videoList ?: mutation
                    .fetchHosterVideos(
                        suwayomi.tachidesk.graphql.mutations.AnimeMutation.FetchHosterVideosInput(
                            source = gogo.id,
                            hosterUrl = firstHoster.hosterUrl,
                            internalData = firstHoster.internalData,
                        ),
                    ).get()!!
                    .videos
            assertTrue(videos.isNotEmpty(), "videos must not be empty for ${firstHoster.hosterName}")
            assertTrue(videos.first().videoUrl.isNotBlank())
            println("4.6 PASS: ${firstAnime.title} ep=${firstEpisode.name} hoster=${firstHoster.hosterName} videos=${videos.size}")
            Unit
        }
}
