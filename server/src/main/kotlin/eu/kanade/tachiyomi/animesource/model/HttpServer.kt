package eu.kanade.tachiyomi.animesource.model

import fi.iki.elonen.NanoHTTPD

/**
 * Local embedded HTTP server an [eu.kanade.tachiyomi.animesource.online.AnimeHttpSource]
 * can provide via `createHttpServer()` (extensions-lib newer than 16 —
 * e.g. AnimeKai 16.14 was compiled against it). The fork does not start
 * these servers; the class exists so such extensions link and load
 * (browse/details work; streams that need the localhost proxy are
 * rejected clearly at video-resolution time).
 */
abstract class HttpServer(port: Int = 0) : NanoHTTPD(port)
