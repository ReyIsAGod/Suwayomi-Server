package suwayomi.tachidesk.manga.impl.extension.github

/*
 * Copyright (C) Contributors to the Suwayomi project
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

// Anime extension repositories (Aniyomi/Yūzōnō/Salmanbappi/…) publish the same
// Extension Store V2 protobuf *shape* as Keiyoushi, but their Extension
// message puts `sources` at field 9 (manga repos use field 8) and some
// entries carry field 8 as a varint flag (torrent extensions). Decoding those
// indexes with the manga schema throws a protobuf wire-type error and loses
// the whole repository, so anime stores get their own tolerant schema here:
// unknown fields are skipped (ProtoBuf default), and `sources` is read from
// field 9. Everything else (name/badge/signing key/contact, extension
// fields 1–7) matches NetworkExtensionStore.

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.protobuf.ProtoNumber
import suwayomi.tachidesk.manga.model.dataclass.ContentWarning
import suwayomi.tachidesk.manga.model.dataclass.ExtensionInfo
import suwayomi.tachidesk.manga.model.dataclass.ExtensionSource
import suwayomi.tachidesk.manga.model.dataclass.ExtensionStore

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class AnimeNetworkExtensionStore(
    @ProtoNumber(1) val name: String,
    @ProtoNumber(2) val badgeLabel: String,
    @ProtoNumber(3) val signingKey: String,
    @ProtoNumber(4) val contact: NetworkExtensionStore.Contact,
    @ProtoNumber(101) val extensionList: ExtensionList?,
    @ProtoNumber(102) val extensionListUrl: String?,
) : BaseNetworkExtensionStore {
    // Field/property names intentionally mirror NetworkExtensionStore so the
    // shared decode helpers in ExtensionStoreService can treat both alike.
    @Serializable
    data class ExtensionList(
        @ProtoNumber(1) val extensions: List<Extension>,
    )

    @Serializable
    data class Extension(
        @ProtoNumber(1) val name: String,
        @ProtoNumber(2) val packageName: String,
        @ProtoNumber(3) val resources: NetworkExtensionStore.Resources,
        @ProtoNumber(4) val extensionLib: String,
        @ProtoNumber(5) val versionCode: Long,
        @ProtoNumber(6) val versionName: String,
        @ProtoNumber(7) val contentWarning: NetworkExtensionStore.ContentWarning,
        // Anime repos: sources live at field 9 (manga: field 8). Field 8 in
        // anime indexes is an unrelated varint flag on a few extensions —
        // declaring it here as anything length-delimited would break decode.
        @ProtoNumber(9) val sources: List<Source> = emptyList(),
    )

    @Serializable
    data class Source(
        @ProtoNumber(1) val id: Long,
        @ProtoNumber(2) val name: String,
        @ProtoNumber(3) val language: String,
        @ProtoNumber(4) val homeUrl: String = "",
        @ProtoNumber(5) val mirrorUrls: List<String> = emptyList(),
        @ProtoNumber(7) val message: String? = null,
    )

    override fun toExtensionStore(indexUrl: String): ExtensionStore =
        ExtensionStore(
            indexUrl = indexUrl,
            name = name,
            badgeLabel = badgeLabel,
            signingKey = signingKey,
            contact =
                ExtensionStore.Contact(
                    website = contact.website,
                    discord = contact.discord,
                ),
            isLegacy = false,
            extensionListUrl = extensionListUrl,
        )
}

fun AnimeNetworkExtensionStore.ExtensionList.toExtensionInfos(store: ExtensionStore): List<ExtensionInfo> =
    extensions.map { extension ->
        val lang = extension.sources.map { it.language }.toSet()
        ExtensionInfo(
            storeIndexUrl = store.indexUrl,
            name = extension.name,
            pkgName = extension.packageName,
            apkUrl = extension.resources.apkUrl,
            jarUrl = extension.resources.jarUrl,
            iconUrl = extension.resources.iconUrl,
            extensionLib = extension.extensionLib,
            versionCode = extension.versionCode,
            versionName = extension.versionName,
            lang = if (lang.size == 1) lang.first() else "all",
            contentWarning = kotlinContentWarning(extension.contentWarning),
            sources =
                extension.sources.map { source ->
                    ExtensionSource(
                        id = source.id,
                        name = source.name,
                        lang = source.language,
                        homeUrl = source.homeUrl,
                        message = source.message,
                        contentWarning = kotlinContentWarning(extension.contentWarning),
                    )
                },
        )
    }

private fun kotlinContentWarning(warning: NetworkExtensionStore.ContentWarning): ContentWarning =
    when (warning) {
        NetworkExtensionStore.ContentWarning.SAFE,
        NetworkExtensionStore.ContentWarning.UNSPECIFIED,
        -> ContentWarning.SAFE

        NetworkExtensionStore.ContentWarning.MIXED -> ContentWarning.MIXED
        NetworkExtensionStore.ContentWarning.NSFW -> ContentWarning.NSFW
    }
