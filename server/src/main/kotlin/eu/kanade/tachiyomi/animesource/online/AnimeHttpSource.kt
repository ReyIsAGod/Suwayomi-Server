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
import eu.kanade.tachiyomi.network.awaitSuccess
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import uy.kohesive.injekt.injectLazy
import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest

/**
 * Extensions-lib v16 surface implemented for Suwayomi-Server.
 * Signatures match the published v16 stubs exactly so real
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

    override suspend fun getPopularAnime(page: Int): AnimesPage =
        client.newCall(popularAnimeRequest(page)).awaitSuccess().let { r -> popularAnimeParse(r) }

    protected abstract fun popularAnimeRequest(page: Int): Request

    protected abstract fun popularAnimeParse(response: Response): AnimesPage

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage =
        client.newCall(searchAnimeRequest(page, query, filters)).awaitSuccess().let { r -> searchAnimeParse(r) }

    protected abstract fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request

    protected abstract fun searchAnimeParse(response: Response): AnimesPage

    override suspend fun getLatestUpdates(page: Int): AnimesPage =
        client.newCall(latestUpdatesRequest(page)).awaitSuccess().let { r -> latestUpdatesParse(r) }

    protected abstract fun latestUpdatesRequest(page: Int): Request

    protected abstract fun latestUpdatesParse(response: Response): AnimesPage

    override suspend fun getAnimeDetails(anime: SAnime): SAnime =
        client.newCall(animeDetailsRequest(anime)).awaitSuccess()
            .let { r -> animeDetailsParse(r).apply { initialized = true } }

    open fun animeDetailsRequest(anime: SAnime): Request = GET(baseUrl + anime.url, headers)

    protected abstract fun animeDetailsParse(response: Response): SAnime

    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> =
        client.newCall(episodeListRequest(anime)).awaitSuccess().let { r -> episodeListParse(r) }

    protected open fun episodeListRequest(anime: SAnime): Request = GET(baseUrl + anime.url, headers)

    protected abstract fun episodeListParse(response: Response): List<SEpisode>

    override suspend fun getSeasonList(anime: SAnime): List<SAnime> =
        client.newCall(seasonListRequest(anime)).awaitSuccess().let { r -> seasonListParse(r) }

    protected open fun seasonListRequest(anime: SAnime): Request = GET(baseUrl + anime.url, headers)

    protected abstract fun seasonListParse(response: Response): List<SAnime>

    override suspend fun getHosterList(episode: SEpisode): List<Hoster> =
        try {
            client.newCall(hosterListRequest(episode)).awaitSuccess().let { r -> hosterListParse(r) }
        } catch (e: UnsupportedOperationException) {
            // Legacy sources (e.g. pinned AllAnime) implement only
            // `getVideoList(SEpisode)` and never override the hoster hooks.
            // Bridge them: resolve videos for the episode and expose one
            // eager pseudo-hoster, exactly like Aniyomi's fallback chain.
            val legacy = legacyEpisodeVideoList(episode)
            if (legacy == null) throw e
            listOf(Hoster(hosterUrl = "", hosterName = Hoster.NO_HOSTER_LIST, videoList = legacy))
        }

    protected open fun hosterListRequest(episode: SEpisode): Request = GET(baseUrl + episode.url, headers)

    protected abstract fun hosterListParse(response: Response): List<Hoster>

    override suspend fun getVideoList(hoster: Hoster): List<Video> =
        client.newCall(videoListRequest(hoster)).awaitSuccess().let { r -> videoListParse(r, hoster) }

    protected open fun videoListRequest(hoster: Hoster): Request = GET(hoster.hosterUrl, headers)

    protected open fun videoListParse(response: Response, hoster: Hoster): List<Video> =
        throw UnsupportedOperationException()

    /**
     * Legacy bridge: several v16-era extensions override only
     * `getVideoList(SEpisode)` (a concrete method with no v16 interface
     * declaration). Invoke it reflectively when present and declared below
     * [AnimeHttpSource] in the hierarchy; return null when absent so the
     * original unsupported-hosters error surfaces unchanged.
     */
    @Suppress("UNCHECKED_CAST")
    private suspend fun legacyEpisodeVideoList(episode: SEpisode): List<Video>? {
        val method = generateSequence(javaClass as Class<*>) { it.superclass }
            .takeWhile { it != AnimeHttpSource::class.java }
            .firstNotNullOfOrNull { cls ->
                cls.declaredMethods.firstOrNull {
                    it.name == "getVideoList" && it.parameterCount == 2 &&
                        it.parameterTypes[0] == SEpisode::class.java
                }
            } ?: return null
        method.isAccessible = true
        return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            try {
                val r = method.invoke(this, episode, cont)
                // A suspend function returns COROUTINE_SUSPENDED when it
                // actually suspends; the continuation is resumed by the
                // callee in that case, so only resume synchronously here
                // for an immediate (non-suspended) result.
                @Suppress("UNCHECKED_CAST")
                if (r is List<*>) {
                    cont.resumeWith(Result.success(r as List<Video>))
                }
            } catch (e: java.lang.reflect.InvocationTargetException) {
                cont.resumeWith(Result.failure(e.cause ?: e))
            } catch (e: Exception) {
                cont.resumeWith(Result.failure(e))
            }
        }
    }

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
    open suspend fun getVideoUrl(video: Video): String =
        client.newCall(videoUrlRequest(video)).awaitSuccess().let { r -> videoUrlParse(r) }

    protected open fun videoUrlRequest(video: Video): Request = GET(video.videoUrl, headers)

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
