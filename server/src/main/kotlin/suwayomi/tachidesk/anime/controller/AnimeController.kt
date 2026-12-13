package suwayomi.tachidesk.anime.controller

import io.javalin.http.HttpStatus
import suwayomi.tachidesk.anime.impl.AnimeThumbnail
import suwayomi.tachidesk.server.JavalinSetup.Attribute
import suwayomi.tachidesk.server.JavalinSetup.future
import suwayomi.tachidesk.server.JavalinSetup.getAttribute
import suwayomi.tachidesk.server.user.requireUser
import suwayomi.tachidesk.server.util.handler
import suwayomi.tachidesk.server.util.pathParam
import suwayomi.tachidesk.server.util.withOperation
import kotlin.time.Duration.Companion.days

object AnimeController {
    val thumbnail =
        handler(
            pathParam<Int>("animeId"),
            documentWith = {
                withOperation {
                    summary("Get an anime thumbnail")
                    description("Get an anime thumbnail from the source or the cache.")
                }
            },
            behaviorOf = { ctx, animeId ->
                ctx.getAttribute(Attribute.TachideskUser).requireUser()
                ctx.future {
                    future { AnimeThumbnail.getAnimeThumbnail(animeId) }
                        .thenApply {
                            ctx.header("content-type", it.second)
                            val httpCacheSeconds = 1.days.inWholeSeconds
                            ctx.header("cache-control", "max-age=$httpCacheSeconds")
                            ctx.result(it.first)
                        }
                }
            },
            withResults = {
                image(HttpStatus.OK)
                httpCode(HttpStatus.NOT_FOUND)
            },
        )
}
