package suwayomi.tachidesk.graphql.queries

import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.suspendTransaction
import suwayomi.tachidesk.anime.model.table.AnimeSourceTable
import suwayomi.tachidesk.graphql.directives.RequireAuth
import suwayomi.tachidesk.graphql.types.AnimeSourceNodeList
import suwayomi.tachidesk.graphql.types.AnimeSourceNodeList.Companion.toNodeList
import suwayomi.tachidesk.graphql.types.AnimeSourceType
import suwayomi.tachidesk.server.JavalinSetup.future
import java.util.concurrent.CompletableFuture

class AnimeQuery {
    @RequireAuth
    fun animeSources(): CompletableFuture<AnimeSourceNodeList> =
        future {
            suspendTransaction {
                AnimeSourceTable
                    .selectAll()
                    .mapNotNull { AnimeSourceType(it) }
                    .toNodeList()
            }
        }
}
