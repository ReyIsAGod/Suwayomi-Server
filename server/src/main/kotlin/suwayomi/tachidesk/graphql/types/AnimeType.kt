package suwayomi.tachidesk.graphql.types

import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import suwayomi.tachidesk.anime.impl.AnimeList
import suwayomi.tachidesk.anime.impl.util.source.GetAnimeSource
import suwayomi.tachidesk.anime.model.table.AnimeExtensionTable
import suwayomi.tachidesk.anime.model.table.AnimeSourceTable
import suwayomi.tachidesk.anime.model.table.AnimeTable
import suwayomi.tachidesk.anime.model.table.EpisodeTable
import suwayomi.tachidesk.graphql.server.primitives.Cursor
import suwayomi.tachidesk.graphql.server.primitives.Edge
import suwayomi.tachidesk.graphql.server.primitives.Node
import suwayomi.tachidesk.graphql.server.primitives.NodeList
import suwayomi.tachidesk.graphql.server.primitives.PageInfo
import suwayomi.tachidesk.manga.model.dataclass.ContentWarning
import suwayomi.tachidesk.manga.model.dataclass.toGenreList

class AnimeSourceType(
    val id: Long,
    val name: String,
    val lang: String,
    val contentWarning: ContentWarning,
    val supportsLatest: Boolean,
    val pkgName: String,
) : Node {
    constructor(row: ResultRow, extensionRow: ResultRow, source: AnimeCatalogueSource) : this(
        id = row[AnimeSourceTable.id].value,
        name = row[AnimeSourceTable.name],
        lang = row[AnimeSourceTable.lang],
        contentWarning = ContentWarning.valueOf(row[AnimeSourceTable.contentWarning]),
        supportsLatest = source.supportsLatest,
        pkgName = extensionRow[AnimeExtensionTable.pkgName],
    )
}

suspend fun AnimeSourceType(row: ResultRow): AnimeSourceType? {
    val source =
        GetAnimeSource.getSourceOrNull(row[AnimeSourceTable.id].value) as? AnimeCatalogueSource ?: return null
    val extensionRow =
        if (row.hasValue(AnimeExtensionTable.id)) {
            row
        } else {
            AnimeExtensionTable
                .selectAll()
                .where { AnimeExtensionTable.id eq row[AnimeSourceTable.extension] }
                .first()
        }
    return AnimeSourceType(row, extensionRow, source)
}

data class AnimeSourceNodeList(
    override val nodes: List<AnimeSourceType>,
    override val edges: List<AnimeSourceEdge>,
    override val pageInfo: PageInfo,
    override val totalCount: Int,
) : NodeList() {
    data class AnimeSourceEdge(
        override val cursor: Cursor,
        override val node: AnimeSourceType,
    ) : Edge()

    companion object {
        fun List<AnimeSourceType>.toNodeList(): AnimeSourceNodeList =
            AnimeSourceNodeList(
                nodes = this,
                edges =
                    if (isEmpty()) {
                        emptyList()
                    } else {
                        listOf(
                            AnimeSourceEdge(Cursor("0"), first()),
                            AnimeSourceEdge(Cursor(lastIndex.toString()), last()),
                        )
                    },
                pageInfo =
                    PageInfo(
                        hasNextPage = false,
                        hasPreviousPage = false,
                        startCursor = Cursor("0"),
                        endCursor = Cursor(lastIndex.toString()),
                    ),
                totalCount = size,
            )
    }
}

class AnimeType(
    val id: Int,
    val sourceId: Long,
    val url: String,
    val title: String,
    val thumbnailUrl: String?,
    val backgroundUrl: String?,
    val description: String?,
    val author: String?,
    val artist: String?,
    val genre: List<String>,
    val status: Int,
    val seasonNumber: Double,
    val initialized: Boolean,
    val lastFetchedAt: Long?,
) : Node {
    constructor(row: ResultRow) : this(
        id = row[AnimeTable.id].value,
        sourceId = row[AnimeTable.sourceReference],
        url = row[AnimeTable.url],
        title = row[AnimeTable.title],
        thumbnailUrl = row[AnimeTable.thumbnailUrl]?.let { AnimeList.proxyThumbnailUrl(row[AnimeTable.id].value) },
        backgroundUrl = row[AnimeTable.backgroundUrl],
        description = row[AnimeTable.description],
        author = row[AnimeTable.author],
        artist = row[AnimeTable.artist],
        genre = row[AnimeTable.genre].toGenreList(),
        status = row[AnimeTable.status],
        seasonNumber = row[AnimeTable.seasonNumber],
        initialized = row[AnimeTable.initialized],
        lastFetchedAt = row[AnimeTable.lastFetchedAt],
    )
}

class EpisodeType(
    val id: Int,
    val url: String,
    val name: String,
    val episodeNumber: Float,
    val filler: Boolean,
    val scanlator: String?,
    val uploadDate: Long,
    val summary: String?,
    val previewUrl: String?,
    val sourceOrder: Int,
    val fetchedAt: Long,
    val animeId: Int,
) : Node {
    constructor(row: ResultRow) : this(
        id = row[EpisodeTable.id].value,
        url = row[EpisodeTable.url],
        name = row[EpisodeTable.name],
        episodeNumber = row[EpisodeTable.episodeNumber],
        filler = row[EpisodeTable.filler],
        scanlator = row[EpisodeTable.scanlator],
        uploadDate = row[EpisodeTable.dateUpload],
        summary = row[EpisodeTable.summary],
        previewUrl = row[EpisodeTable.previewUrl],
        sourceOrder = row[EpisodeTable.sourceOrder],
        fetchedAt = row[EpisodeTable.fetchedAt],
        animeId = row[EpisodeTable.anime].value,
    )
}

data class TrackType(
    val url: String,
    val lang: String,
) {
    constructor(track: Track) : this(url = track.url, lang = track.lang)
}

data class TimeStampType(
    val start: Double,
    val end: Double,
    val name: String,
    val type: String,
) {
    constructor(timeStamp: TimeStamp) : this(
        start = timeStamp.start,
        end = timeStamp.end,
        name = timeStamp.name,
        type = timeStamp.type.name,
    )
}

data class VideoType(
    val videoUrl: String,
    val videoTitle: String,
    val resolution: Int?,
    val bitrate: Int?,
    val preferred: Boolean,
    val headers: List<String>,
    val subtitleTracks: List<TrackType>,
    val audioTracks: List<TrackType>,
    val timestamps: List<TimeStampType>,
    val mpvArgs: List<String>,
    val ffmpegStreamArgs: List<String>,
    val ffmpegVideoArgs: List<String>,
) {
    constructor(video: Video) : this(
        videoUrl = video.videoUrl,
        videoTitle = video.videoTitle,
        resolution = video.resolution,
        bitrate = video.bitrate,
        preferred = video.preferred,
        headers = video.headers?.let { h -> h.names().map { name -> "$name: ${h[name]}" } } ?: emptyList(),
        subtitleTracks = video.subtitleTracks.map { TrackType(it) },
        audioTracks = video.audioTracks.map { TrackType(it) },
        timestamps = video.timestamps.map { TimeStampType(it) },
        mpvArgs = video.mpvArgs.flatMap { listOf(it.first, it.second) },
        ffmpegStreamArgs = video.ffmpegStreamArgs.flatMap { listOf(it.first, it.second) },
        ffmpegVideoArgs = video.ffmpegVideoArgs.flatMap { listOf(it.first, it.second) },
    )
}

data class HosterType(
    val hosterUrl: String,
    val hosterName: String,
    val internalData: String,
    val lazy: Boolean,
    val videoList: List<VideoType>?,
) {
    constructor(hoster: Hoster) : this(
        hosterUrl = hoster.hosterUrl,
        hosterName = hoster.hosterName,
        internalData = hoster.internalData,
        lazy = hoster.lazy,
        videoList = hoster.videoList?.map { VideoType(it) },
    )
}
