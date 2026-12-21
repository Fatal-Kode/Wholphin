package com.github.damontecres.wholphin.test

import com.github.damontecres.wholphin.data.model.HomeGetItemsFilter
import com.github.damontecres.wholphin.data.model.HomeRowConfig
import com.github.damontecres.wholphin.data.model.isSupportedHomeRow
import com.github.damontecres.wholphin.ui.playback.playable
import com.github.damontecres.wholphin.util.liveTvItemKinds
import com.github.damontecres.wholphin.util.supportItemKinds
import com.github.damontecres.wholphin.util.supportedCollectionTypes
import com.github.damontecres.wholphin.util.supportedPlayableTypes
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.junit.Assert
import org.junit.Test

class TestRemovedFeatures {
    @Test
    fun `Live TV is excluded while movies and episodes remain supported`() {
        Assert.assertFalse(CollectionType.LIVETV in supportedCollectionTypes)
        Assert.assertTrue(CollectionType.MOVIES in supportedCollectionTypes)
        Assert.assertTrue(CollectionType.TVSHOWS in supportedCollectionTypes)
        liveTvItemKinds.forEach {
            Assert.assertFalse(it in supportItemKinds)
            Assert.assertFalse(it in supportedPlayableTypes)
            Assert.assertFalse(it.playable)
        }
        Assert.assertTrue(BaseItemKind.MOVIE.playable)
        Assert.assertTrue(BaseItemKind.EPISODE.playable)
    }

    @Test
    fun `Legacy TV rows are rejected while movie rows remain available`() {
        val removed = listOf(
            HomeRowConfig.Recordings(),
            HomeRowConfig.TvPrograms(),
            HomeRowConfig.TvChannels(),
            HomeRowConfig.Favorite(BaseItemKind.TV_CHANNEL),
            HomeRowConfig.GetItems("Live programmes", HomeGetItemsFilter(includeItemTypes = listOf(BaseItemKind.PROGRAM))),
            HomeRowConfig.CustomEndpoint("/LiveTv/Channels", "Channels"),
        )
        removed.forEach { Assert.assertFalse(it.isSupportedHomeRow()) }
        Assert.assertTrue(HomeRowConfig.ContinueWatching().isSupportedHomeRow())
        Assert.assertTrue(HomeRowConfig.Favorite(BaseItemKind.MOVIE).isSupportedHomeRow())
        Assert.assertTrue(HomeRowConfig.GetItems("Movies", HomeGetItemsFilter(includeItemTypes = listOf(BaseItemKind.MOVIE))).isSupportedHomeRow())
    }
}
