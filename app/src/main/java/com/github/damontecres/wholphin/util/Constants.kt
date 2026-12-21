package com.github.damontecres.wholphin.util

import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType

// Retain these identifiers for decoding saved server data, but never offer them for playback.
val liveTvItemKinds =
    setOf(
        BaseItemKind.TV_CHANNEL,
        BaseItemKind.TV_PROGRAM,
        BaseItemKind.LIVE_TV_CHANNEL,
        BaseItemKind.LIVE_TV_PROGRAM,
        BaseItemKind.PROGRAM,
        BaseItemKind.RECORDING,
    )

val supportItemKinds =
    setOf(
        BaseItemKind.MOVIE,
        BaseItemKind.EPISODE,
        BaseItemKind.SERIES,
        BaseItemKind.VIDEO,
        BaseItemKind.MUSIC_VIDEO,
        BaseItemKind.SEASON,
        BaseItemKind.COLLECTION_FOLDER,
        BaseItemKind.FOLDER,
        BaseItemKind.USER_VIEW,
    )

val supportedCollectionTypes =
    setOf(
        CollectionType.MOVIES,
        CollectionType.TVSHOWS,
        CollectionType.HOMEVIDEOS,
        CollectionType.PLAYLISTS,
        CollectionType.BOXSETS,
        CollectionType.MUSICVIDEOS,
        CollectionType.FOLDERS,
        CollectionType.PHOTOS,
        null, // Mixed
    )

val supportedPlayableTypes =
    setOf(
        BaseItemKind.MOVIE,
        BaseItemKind.EPISODE,
        BaseItemKind.VIDEO,
        BaseItemKind.MUSIC_VIDEO,
        BaseItemKind.SEASON,
        BaseItemKind.SERIES,
        BaseItemKind.BOX_SET,
        BaseItemKind.PLAYLIST,
    )

val supportedShufflableTypes =
    setOf(
        BaseItemKind.SEASON,
        BaseItemKind.SERIES,
        BaseItemKind.BOX_SET,
        BaseItemKind.PLAYLIST,
    )
