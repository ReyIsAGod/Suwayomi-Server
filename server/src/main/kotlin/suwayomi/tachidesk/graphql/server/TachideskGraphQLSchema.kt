/*
 * Copyright (C) Contributors to the Suwayomi project
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package suwayomi.tachidesk.graphql.server

import com.expediagroup.graphql.generator.SchemaGeneratorConfig
import com.expediagroup.graphql.generator.TopLevelObject
import com.expediagroup.graphql.generator.directives.KotlinDirectiveWiringFactory
import com.expediagroup.graphql.generator.hooks.FlowSubscriptionSchemaGeneratorHooks
import com.expediagroup.graphql.generator.toSchema
import graphql.schema.GraphQLSchema
import graphql.schema.GraphQLType
import io.javalin.http.UploadedFile
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import suwayomi.tachidesk.graphql.directives.RequireAuthDirectiveWiring
import suwayomi.tachidesk.graphql.mutations.AnimeMutation
import suwayomi.tachidesk.graphql.mutations.ChapterMutation
import suwayomi.tachidesk.graphql.mutations.ExtensionMutation
import suwayomi.tachidesk.graphql.mutations.ExtensionStoreMutation
import suwayomi.tachidesk.graphql.mutations.MangaMutation
import suwayomi.tachidesk.graphql.mutations.SourceMutation
import suwayomi.tachidesk.graphql.queries.AnimeQuery
import suwayomi.tachidesk.graphql.queries.ChapterQuery
import suwayomi.tachidesk.graphql.queries.ExtensionQuery
import suwayomi.tachidesk.graphql.queries.ExtensionStoreQuery
import suwayomi.tachidesk.graphql.queries.MangaQuery
import suwayomi.tachidesk.graphql.queries.SourceQuery
import suwayomi.tachidesk.graphql.server.primitives.Cursor
import suwayomi.tachidesk.graphql.server.primitives.GraphQLCursor
import suwayomi.tachidesk.graphql.server.primitives.GraphQLDurationAsString
import suwayomi.tachidesk.graphql.server.primitives.GraphQLLongAsString
import suwayomi.tachidesk.graphql.server.primitives.GraphQLUpload
import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.time.Duration

class CustomSchemaGeneratorHooks : FlowSubscriptionSchemaGeneratorHooks() {
    override val wiringFactory =
        KotlinDirectiveWiringFactory(
            manualWiring = mapOf("requireAuth" to RequireAuthDirectiveWiring()),
        )

    override fun willGenerateGraphQLType(type: KType): GraphQLType? =
        when (type.classifier as? KClass<*>) {
            // encode to string for JS
            Long::class -> GraphQLLongAsString

            // encode Duration as ISO-8601 string
            Duration::class -> GraphQLDurationAsString

            Cursor::class -> GraphQLCursor

            UploadedFile::class -> GraphQLUpload

            else -> super.willGenerateGraphQLType(type)
        }
}

object GraphQLSchemaProvider {
    @OptIn(DelicateCoroutinesApi::class)
    var schemaFuture =
        GlobalScope.async {
            toSchema(
                config =
                    SchemaGeneratorConfig(
                        supportedPackages = listOf("suwayomi.tachidesk.graphql"),
                        introspectionEnabled = true,
                        hooks = CustomSchemaGeneratorHooks(),
                    ),
                queries =
                    listOf(
                        TopLevelObject(AnimeQuery()),
                        TopLevelObject(ChapterQuery()),
                        TopLevelObject(ExtensionQuery()),
                        TopLevelObject(ExtensionStoreQuery()),
                        TopLevelObject(MangaQuery()),
                        TopLevelObject(SourceQuery()),
                    ),
                mutations =
                    listOf(
                        TopLevelObject(AnimeMutation()),
                        TopLevelObject(ChapterMutation()),
                        TopLevelObject(ExtensionMutation()),
                        TopLevelObject(ExtensionStoreMutation()),
                        TopLevelObject(MangaMutation()),
                        TopLevelObject(SourceMutation()),
                    ),
            )
        }

    suspend fun getSchema(): GraphQLSchema = schemaFuture.await()

    fun init() {
        @OptIn(DelicateCoroutinesApi::class)
        GlobalScope.launch {
            getSchema()
        }
    }
}
