package suwayomi.tachidesk.anime.impl.util.source

import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video

class StubAnimeSource(
    override val id: Long,
) : AnimeCatalogueSource {
    override val name: String = "StubAnimeSource($id)"
    override val lang: String = "en"
    override val supportsLatest: Boolean = false

    override fun getFilterList(): AnimeFilterList = AnimeFilterList()

    override suspend fun getPopularAnime(page: Int): AnimesPage = throw UnsupportedOperationException("Stub anime source $id")

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage =
        throw UnsupportedOperationException("Stub anime source $id")

    override suspend fun getLatestUpdates(page: Int): AnimesPage = throw UnsupportedOperationException("Stub anime source $id")

    override suspend fun getAnimeDetails(anime: SAnime): SAnime = throw UnsupportedOperationException("Stub anime source $id")

    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> =
        throw UnsupportedOperationException("Stub anime source $id")

    override suspend fun getSeasonList(anime: SAnime): List<SAnime> = throw UnsupportedOperationException("Stub anime source $id")

    override suspend fun getHosterList(episode: SEpisode): List<Hoster> =
        throw UnsupportedOperationException("Stub anime source $id")

    override suspend fun getVideoList(hoster: Hoster): List<Video> = throw UnsupportedOperationException("Stub anime source $id")
}
