package eu.kanade.tachiyomi.animesource.online

import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.HttpServer
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.asObservableSuccess
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import rx.Observable
import suwayomi.tachidesk.manga.impl.util.lang.awaitSingle
import uy.kohesive.injekt.injectLazy
import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException

/**
 * Extensions-lib v14 and v16 surface implemented for Suwayomi-Server.
 * Signatures match the published stubs so real
 * `.animeextension.` APKs link against these classes.
 */
abstract class AnimeHttpSource : AnimeCatalogueSource {
    protected val network: NetworkHelper by injectLazy()

    abstract val baseUrl: String

    open val versionId: Int = 1

    override val id: Long by lazy { generateId(name, lang, versionId) }

    val headers: Headers by lazy { headersBuilder().build() }

    open val client: OkHttpClient get() = network.client

    protected fun generateId(name: String, lang: String, versionId: Int): Long {
        val key = "${name.lowercase()}/$lang/$versionId"
        val bytes = MessageDigest.getInstance("MD5").digest(key.toByteArray())
        return (0..7).map { bytes[it].toLong() and 0xff shl 8 * (7 - it) }.reduce(Long::or) and Long.MAX_VALUE
    }

    protected open fun headersBuilder(): Headers.Builder =
        Headers.Builder().apply { add("User-Agent", network.defaultUserAgentProvider()) }

    override fun toString(): String = "$name (${lang.uppercase()})"

    private suspend fun <T> Observable<T>.awaitIO(): T = withContext(Dispatchers.IO) { awaitSingle() }

    override suspend fun getPopularAnime(page: Int): AnimesPage = fetchPopularAnime(page).awaitIO()

    override fun fetchPopularAnime(page: Int): Observable<AnimesPage> =
        client.newCall(popularAnimeRequest(page)).asObservableSuccess().map { popularAnimeParse(it) }

    protected abstract fun popularAnimeRequest(page: Int): Request

    protected abstract fun popularAnimeParse(response: Response): AnimesPage

    override suspend fun getSearchAnime(
        page: Int,
        query: String,
        filters: AnimeFilterList,
    ): AnimesPage = fetchSearchAnime(page, query, filters).awaitIO()

    override fun fetchSearchAnime(
        page: Int,
        query: String,
        filters: AnimeFilterList,
    ): Observable<AnimesPage> =
        client.newCall(searchAnimeRequest(page, query, filters)).asObservableSuccess().map { searchAnimeParse(it) }

    protected abstract fun searchAnimeRequest(
        page: Int,
        query: String,
        filters: AnimeFilterList,
    ): Request

    protected abstract fun searchAnimeParse(response: Response): AnimesPage

    override suspend fun getLatestUpdates(page: Int): AnimesPage = fetchLatestUpdates(page).awaitIO()

    override fun fetchLatestUpdates(page: Int): Observable<AnimesPage> =
        client.newCall(latestUpdatesRequest(page)).asObservableSuccess().map { latestUpdatesParse(it) }

    protected abstract fun latestUpdatesRequest(page: Int): Request

    protected abstract fun latestUpdatesParse(response: Response): AnimesPage

    override suspend fun getAnimeDetails(anime: SAnime): SAnime = fetchAnimeDetails(anime).awaitIO()

    override fun fetchAnimeDetails(anime: SAnime): Observable<SAnime> =
        client
            .newCall(animeDetailsRequest(anime))
            .asObservableSuccess()
            .map { animeDetailsParse(it).apply { initialized = true } }

    open fun animeDetailsRequest(anime: SAnime): Request = GET(baseUrl + anime.url, headers)

    protected abstract fun animeDetailsParse(response: Response): SAnime

    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> = fetchEpisodeList(anime).awaitIO()

    override fun fetchEpisodeList(anime: SAnime): Observable<List<SEpisode>> =
        client.newCall(episodeListRequest(anime)).asObservableSuccess().map { episodeListParse(it) }

    protected open fun episodeListRequest(anime: SAnime): Request = GET(baseUrl + anime.url, headers)

    protected abstract fun episodeListParse(response: Response): List<SEpisode>

    override suspend fun getSeasonList(anime: SAnime): List<SAnime> =
        client.newCall(seasonListRequest(anime)).awaitSuccess().let { r -> seasonListParse(r) }

    protected open fun seasonListRequest(anime: SAnime): Request = GET(baseUrl + anime.url, headers)

    protected open fun seasonListParse(response: Response): List<SAnime> = throw UnsupportedOperationException()

    override suspend fun getHosterList(episode: SEpisode): List<Hoster> {
        if (!implementsHosters) return episodeHosterList(episode)

        return try {
            client.newCall(hosterListRequest(episode)).awaitSuccess().let { r -> hosterListParse(r) }
        } catch (e: UnsupportedOperationException) {
            // Lib 16 sources that stub out the hoster hooks and only implement getVideoList(SEpisode).
            episodeHosterList(episode)
        }
    }

    protected open fun hosterListRequest(episode: SEpisode): Request = GET(baseUrl + episode.url, headers)

    protected open fun hosterListParse(response: Response): List<Hoster> = throw UnsupportedOperationException()

    /** False for lib 14 extensions, which know nothing about hosters. */
    private val implementsHosters: Boolean by lazy {
        generateSequence(javaClass as Class<*>) { it.superclass }
            .takeWhile { it != AnimeHttpSource::class.java }
            .any { cls ->
                cls.declaredMethods.any {
                    it.name == "hosterListParse" && it.parameterTypes.contentEquals(arrayOf(Response::class.java))
                }
            }
    }

    /** Wraps the episode's videos in the pseudo-hoster, with their URLs already resolved. */
    private suspend fun episodeHosterList(episode: SEpisode): List<Hoster> =
        listOf(Hoster(hosterName = Hoster.NO_HOSTER_LIST, videoList = resolveVideoUrls(getVideoList(episode))))

    /** Lib 14 sources may leave videoUrl null (stored as "null") and supply it through videoUrlParse. */
    @Suppress("DEPRECATION")
    private suspend fun resolveVideoUrls(videos: List<Video>): List<Video> {
        var failure: Exception? = null
        val resolved =
            videos.mapNotNull { video ->
                if (video.videoUrl != "null") return@mapNotNull video
                try {
                    video.apply { videoUrl = getVideoUrl(video) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e
                    null
                }
            }
        if (resolved.isEmpty()) failure?.let { throw it }
        return resolved
    }

    override suspend fun getVideoList(hoster: Hoster): List<Video> =
        client.newCall(videoListRequest(hoster)).awaitSuccess().let { r -> videoListParse(r, hoster) }

    protected open fun videoListRequest(hoster: Hoster): Request = GET(hoster.hosterUrl, headers)

    protected open fun videoListParse(
        response: Response,
        hoster: Hoster,
    ): List<Video> = throw UnsupportedOperationException()

    override suspend fun getVideoList(episode: SEpisode): List<Video> = fetchVideoList(episode).awaitIO()

    override fun fetchVideoList(episode: SEpisode): Observable<List<Video>> =
        client.newCall(videoListRequest(episode)).asObservableSuccess().map { videoListParse(it).sort() }

    protected open fun videoListRequest(episode: SEpisode): Request = GET(baseUrl + episode.url, headers)

    protected open fun videoListParse(response: Response): List<Video> = throw UnsupportedOperationException()

    protected open fun List<Video>.sort(): List<Video> = this

    open suspend fun resolveVideo(video: Video): Video? = video

    /**
     * Newer-API hook (present in some lib-16-labelled APKs such as
     * AnimeKai): a local embedded HTTP server the extension wants started.
     * The fork never starts it — returning a non-null server here only
     * makes the extension load; localhost stream URLs are rejected at
     * video-resolution time with a clear message.
     */
    open fun createHttpServer(): HttpServer? = null

    open fun List<Hoster>.sortHosters(): List<Hoster> = this

    protected open fun List<Video>.sortVideos(): List<Video> = this

    @Deprecated("Use resolveVideo instead")
    open suspend fun getVideoUrl(video: Video): String = fetchVideoUrl(video).awaitIO()

    open fun fetchVideoUrl(video: Video): Observable<String> =
        client.newCall(videoUrlRequest(video)).asObservableSuccess().map { videoUrlParse(it) }

    protected open fun videoUrlRequest(video: Video): Request = GET(video.url.ifEmpty { video.videoUrl }, headers)

    protected open fun videoUrlParse(response: Response): String = throw UnsupportedOperationException()

    fun SEpisode.setUrlWithoutDomain(url: String) {
        this.url = getUrlWithoutDomain(url)
    }

    fun SAnime.setUrlWithoutDomain(url: String) {
        this.url = getUrlWithoutDomain(url)
    }

    private fun getUrlWithoutDomain(orig: String): String =
        try {
            val uri = URI(orig)
            var out = uri.path
            if (uri.query != null) out += "?" + uri.query
            if (uri.fragment != null) out += "#" + uri.fragment
            out
        } catch (_: URISyntaxException) {
            orig
        }

    open fun getAnimeUrl(anime: SAnime): String = animeDetailsRequest(anime).url.toString()

    open fun getEpisodeUrl(episode: SEpisode): String = episode.url

    open fun prepareNewEpisode(episode: SEpisode, anime: SAnime) {}

    override fun getFilterList(): AnimeFilterList = AnimeFilterList()
}
