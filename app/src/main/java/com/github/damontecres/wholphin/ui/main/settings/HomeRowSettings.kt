package com.github.damontecres.wholphin.ui.main.settings

import android.view.Gravity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.filter.filterOptionsFor
import com.github.damontecres.wholphin.data.model.GetItemsFilterOverride
import com.github.damontecres.wholphin.data.model.HomeRowConfig
import com.github.damontecres.wholphin.ui.FontAwesome
import com.github.damontecres.wholphin.ui.components.BasicDialog
import com.github.damontecres.wholphin.ui.components.toAnnotatedString
import com.github.damontecres.wholphin.ui.data.SortAndDirection
import com.github.damontecres.wholphin.ui.data.getStringRes
import com.github.damontecres.wholphin.ui.data.rememberSortOptions
import com.github.damontecres.wholphin.ui.preferences.ClickPreference
import com.github.damontecres.wholphin.ui.preferences.PreferenceTitle
import com.github.damontecres.wholphin.ui.preferences.StringInput
import com.github.damontecres.wholphin.ui.preferences.StringInputDialog
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.SortOrder

@Composable
fun HomeRowSettings(
    title: String,
    config: HomeRowConfig,
    onConfigChange: (HomeRowConfig) -> Unit,
    onConfigAction: (HomeRowConfigAction) -> Unit,
    libraries: List<Library>,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        TitleText(title)
        HomeSettingsLazyColumn {
            addAdditionalConfig(
                config = config,
                libraries = libraries,
                onConfigChange = onConfigChange,
                onConfigAction = onConfigAction,
            )
        }
    }
}

private fun LazyListScope.addAdditionalConfig(
    config: HomeRowConfig,
    libraries: List<Library>,
    onConfigChange: (HomeRowConfig) -> Unit,
    onConfigAction: (HomeRowConfigAction) -> Unit,
) {
    when (config) {
        is HomeRowConfig.ContinueWatchingCombined -> {
            item {
                ClickPreference(
                    title = stringResource(R.string.split_into_separate_rows),
                    onClick = { onConfigAction.invoke(HomeRowConfigAction.Split) },
                )
            }
        }

        is HomeRowConfig.ContinueWatching,
        is HomeRowConfig.NextUp,
        -> {
            item {
                ClickPreference(
                    title = stringResource(R.string.combine_continue_next),
                    onClick = { onConfigAction.invoke(HomeRowConfigAction.Combine) },
                )
            }
        }

        is HomeRowConfig.ByParent -> {
            val library = libraries.firstOrNull { it.itemId == config.parentId }
            item {
                var showDialog by remember { mutableStateOf(false) }
                val title = config.title ?: library?.name ?: stringResource(R.string.unknown)
                ListItem(
                    selected = false,
                    onClick = { showDialog = true },
                    headlineContent = {
                        PreferenceTitle(stringResource(R.string.title))
                    },
                    supportingContent = {
                        Text(
                            text = title,
                        )
                    },
                )
                if (showDialog) {
                    StringInputDialog(
                        input =
                            StringInput(
                                title = stringResource(R.string.title),
                                value = title,
                                keyboardOptions =
                                    KeyboardOptions(
                                        capitalization = KeyboardCapitalization.Words,
                                        autoCorrectEnabled = true,
                                        keyboardType = KeyboardType.Text,
                                    ),
                                onSubmit = { title ->
                                    onConfigChange.invoke(config.copy(title = title))
                                    showDialog = false
                                },
                                maxLines = 1,
                                confirmDiscard = false,
                            ),
                        onSave = { title ->
                            onConfigChange.invoke(config.copy(title = title))
                            showDialog = false
                        },
                        onDismissRequest = { showDialog = false },
                        elevation = 3.dp,
                    )
                }
            }
            if (config.filter.override != GetItemsFilterOverride.PERSON) {
                item {
                    val sortOptions = rememberSortOptions(library?.collectionType)
                    val sortAndDirection =
                        remember(config) {
                            config.sort ?: SortAndDirection(
                                ItemSortBy.DEFAULT,
                                SortOrder.ASCENDING,
                            )
                        }
                    var showDialog by remember { mutableStateOf(false) }
                    ListItem(
                        selected = false,
                        onClick = { showDialog = true },
                        headlineContent = {
                            PreferenceTitle(stringResource(R.string.sort))
                        },
                        supportingContent = {
                            Text(
                                text = sortAndDirection.toAnnotatedString(),
                            )
                        },
                    )
                    if (showDialog) {
                        BasicDialog(
                            onDismissRequest = { showDialog = false },
                            properties = DialogProperties(usePlatformDefaultWidth = false),
                            elevation = 5.dp,
                        ) {
                            val dialogWindowProvider = LocalView.current.parent as? DialogWindowProvider
                            dialogWindowProvider?.window?.let { window ->
                                window.setGravity(Gravity.START)
                            }
                            ByParentSortDialogContent(
                                current = sortAndDirection,
                                sortOptions = sortOptions,
                                onClick = {
                                    val newSort =
                                        if (config.sort?.sort == it) {
                                            config.sort.flip()
                                        } else if (it == ItemSortBy.DEFAULT) {
                                            null
                                        } else {
                                            SortAndDirection(it, SortOrder.ASCENDING)
                                        }
                                    onConfigChange.invoke(config.copy(sort = newSort))
                                    showDialog = false
                                },
                                modifier = Modifier.width(320.dp),
                            )
                        }
                    }
                }
            }
            item {
                var showDialog by remember { mutableStateOf(false) }
                val filterOptions = filterOptionsFor(library?.collectionType)
                val filterCount = config.filter.countFilters(filterOptions)
                ListItem(
                    selected = false,
                    onClick = { showDialog = true },
                    headlineContent = {
                        PreferenceTitle(stringResource(R.string.filter))
                    },
                    supportingContent = {
                        Text(
                            text =
                                if (filterCount > 0) {
                                    pluralStringResource(R.plurals.filters, filterCount, filterCount)
                                } else {
                                    stringResource(R.string.none)
                                },
                        )
                    },
                )
                ByParentFilterDialog(
                    show = showDialog,
                    library = library,
                    current = config.filter,
                    onDismissRequest = { showDialog = false },
                    onFilterChange = { newFilter ->
                        onConfigChange.invoke(config.copy(filter = newFilter))
                    },
                )
            }
        }

        else -> {}
    }
}

@Composable
fun ByParentSortDialogContent(
    current: SortAndDirection,
    sortOptions: List<ItemSortBy>,
    onClick: (ItemSortBy) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        contentPadding = PaddingValues(8.dp),
        modifier = modifier,
    ) {
        items(sortOptions) { sort ->
            ListItem(
                selected = sort == current.sort,
                onClick = { onClick.invoke(sort) },
                leadingContent = {
                    Text(
                        fontFamily = FontAwesome,
                        text =
                            if (sort == current.sort) {
                                stringResource(
                                    if (current.direction == SortOrder.ASCENDING) {
                                        R.string.fa_caret_up
                                    } else {
                                        R.string.fa_caret_down
                                    },
                                )
                            } else {
                                ""
                            },
                    )
                },
                headlineContent = {
                    Text(
                        text = stringResource(getStringRes(sort)),
                    )
                },
            )
        }
    }
}
