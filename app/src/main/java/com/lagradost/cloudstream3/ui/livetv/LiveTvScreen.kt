package com.lagradost.cloudstream3.ui.livetv

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.CommonActivity.activity
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.ui.player.GeneratorPlayer
import com.lagradost.cloudstream3.ui.settings.Globals.EMULATOR
import com.lagradost.cloudstream3.ui.settings.Globals.TV
import com.lagradost.cloudstream3.ui.settings.Globals.isLayout
import com.lagradost.cloudstream3.ui.settings.SettingsFragmentScreen.launchSafe
import com.lagradost.cloudstream3.utils.UIHelper.navigate
import com.lagradost.cloudstream4.compose.ActionDialog
import com.lagradost.cloudstream4.compose.BlackButton
import com.lagradost.cloudstream4.compose.BlackTextField
import com.lagradost.cloudstream4.compose.Screen
import com.lagradost.cloudstream4.compose.WhiteButton
import com.lagradost.cloudstream4.compose.WhiteFilterChip
import com.lagradost.cloudstream4.compose.focusOutline
import com.lagradost.cloudstream4.rememberAppSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

object LiveTvScreen : Screen {
    @Composable
    override fun Content() {
        val context = LocalContext.current.applicationContext
        val settings = rememberAppSettings()
        val model = viewModel { LiveTvViewModel(context) }
        val state by model.state.collectAsState()

        var showAdd by rememberSaveable { mutableStateOf(false) }
        var showPlaylists by rememberSaveable { mutableStateOf(false) }
        val grid = rememberLazyGridState()
        // Where the remote was, and if it has to go back there after the player
        var focused by rememberSaveable { mutableStateOf(0) }
        var returnFocus by rememberSaveable { mutableStateOf(false) }
        val channelFocus = remember { FocusRequester() }
        var inside by remember { mutableStateOf(false) }
        val inputMode = LocalInputModeManager.current
        // With a remote: from the side bar straight to the channels, and not to whatever is closest. This screen can
        // also get the focus before the channels are loaded.
        LaunchedEffect(inside, state.total > 0) {
            if (!inside || state.total == 0 || inputMode.inputMode != InputMode.Keyboard) return@LaunchedEffect
            withTimeoutOrNull(2000) {
                model.state.first { it.channels.isNotEmpty() }
                delay(100)
                runCatching { channelFocus.requestFocus() }
            }
        }
        // Played as soon as plain HTTP is allowed
        var waiting by remember { mutableStateOf<Int?>(null) }

        LifecycleResumeEffect(Unit) {
            model.onShown()
            onPauseOrDispose { }
        }

        fun play(index: Int) {
            focused = index
            returnFocus = isLayout(TV or EMULATOR)
            activity?.navigate(
                R.id.global_to_navigation_player,
                GeneratorPlayer.newInstance(LiveTvGenerator(state.channels), index)
            )
        }

        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .onFocusChanged { inside = it.hasFocus }
                .focusGroup()
        ) {
            TopBar(state, model, onAdd = { showAdd = true }, onPlaylists = { showPlaylists = true })

            when {
                !state.ready -> {}
                state.playlist == null -> Message(
                    title = stringResource(R.string.live_empty_title),
                    text = stringResource(R.string.live_empty_text),
                    button = stringResource(R.string.live_add_playlist),
                    onClick = { showAdd = true }
                )
                state.loading -> LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
                state.error != null -> Message(
                    title = stringResource(R.string.live_error_title),
                    text = state.error.orEmpty(),
                    button = stringResource(R.string.live_retry),
                    onClick = { model.load(refresh = true) }
                )
                state.channels.isEmpty() && state.total > 0 -> Message(
                    title = stringResource(R.string.live_nothing_here),
                    text = stringResource(
                        when (state.filter) {
                            LiveFilter.Favourites -> R.string.live_no_favourites
                            LiveFilter.Recent -> R.string.live_no_recent
                            else -> R.string.live_no_match
                        }
                    ),
                    button = null,
                    onClick = {}
                )
                else -> Channels(
                    state, grid, focused, channelFocus,
                    returnFocus = returnFocus,
                    onReturned = { returnFocus = false },
                    onFocus = { focused = it },
                    onFavourite = model::toggleFavourite
                ) { index ->
                    val channel = state.channels[index]
                    if (LiveTvRepository.isPlainHttp(channel.url) && !settings.live.plainHttp.get()) {
                        waiting = index
                        model.askPlainHttp(channel.url)
                    } else {
                        play(index)
                    }
                }
            }
        }

        if (state.askPlainHttp != null) {
            ActionDialog(
                title = stringResource(R.string.live_http_title),
                text = stringResource(R.string.live_http_text),
                confirmText = stringResource(R.string.live_http_allow),
                dismissText = stringResource(R.string.cancel),
                dismiss = {
                    waiting = null
                    model.askPlainHttp(null)
                },
                confirm = {
                    settings.live.plainHttp.set(true)
                    model.askPlainHttp(null)
                    val index = waiting
                    waiting = null
                    if (index != null) play(index) else model.load()
                }
            )
        }
        if (showAdd) AddDialog(model) { showAdd = false }
        if (showPlaylists) PlaylistsDialog(
            state, model,
            onAdd = { showPlaylists = false; showAdd = true },
            onDismiss = { showPlaylists = false }
        )
    }

    @Composable
    private fun TopBar(
        state: LiveTvState,
        model: LiveTvViewModel,
        onAdd: () -> Unit,
        onPlaylists: () -> Unit
    ) {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(top = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
            ) {
                if (state.total > 0) {
                    BlackTextField(
                        value = state.query,
                        placeHolder = stringResource(R.string.live_search, state.total),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        onValueChange = model::setQuery
                    )
                } else {
                    Text(
                        text = stringResource(R.string.live_tv),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f).padding(vertical = 12.dp)
                    )
                }
                Spacer(Modifier.width(6.dp))
                IconAction(
                    icon = if (state.playlist == null) R.drawable.add_24px else R.drawable.ic_baseline_playlist_play_24,
                    label = stringResource(if (state.playlist == null) R.string.live_add_playlist else R.string.live_playlists),
                    onClick = if (state.playlist == null) onAdd else onPlaylists
                )
            }
            if (state.total > 0) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    val fixed = listOf(
                        LiveFilter.All to R.string.live_all,
                        LiveFilter.Favourites to R.string.live_favourites,
                        LiveFilter.Recent to R.string.live_recent
                    )
                    items(fixed) { (filter, label) ->
                        WhiteFilterChip(
                            selected = state.filter == filter,
                            label = stringResource(label),
                            onClick = { model.setFilter(filter) }
                        )
                    }
                    items(state.groups) { group ->
                        WhiteFilterChip(
                            selected = state.filter == LiveFilter.Group(group),
                            label = group,
                            onClick = { model.setFilter(LiveFilter.Group(group)) }
                        )
                    }
                }
            } else {
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    @Composable
    private fun IconAction(icon: Int, label: String, tint: Boolean = false, onClick: () -> Unit) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(48.dp)
                .focusOutline(shape = RoundedCornerShape(24.dp))
                .clip(RoundedCornerShape(24.dp))
                .clickable(onClick = onClick)
                .semantics { contentDescription = label }
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = if (tint) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(24.dp)
            )
        }
    }

    @Composable
    private fun Channels(
        state: LiveTvState,
        grid: LazyGridState,
        focused: Int,
        channelFocus: FocusRequester,
        returnFocus: Boolean,
        onReturned: () -> Unit,
        onFocus: (Int) -> Unit,
        onFavourite: (LiveChannel) -> Unit,
        onPlay: (Int) -> Unit
    ) {
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit) {
            while (true) {
                delay(30_000)
                now = System.currentTimeMillis()
            }
        }
        if (returnFocus) {
            LaunchedEffect(Unit) {
                if (grid.layoutInfo.visibleItemsInfo.none { it.index == focused }) grid.scrollToItem(focused)
                delay(300)
                runCatching { channelFocus.requestFocus() }
                onReturned()
            }
        }
        // The channel that gets the focus has to be on the screen
        val target by remember(focused) {
            derivedStateOf {
                val visible = grid.layoutInfo.visibleItemsInfo
                if (visible.isEmpty() || visible.any { it.index == focused }) focused else visible.first().index
            }
        }
        LazyVerticalGrid(
            state = grid,
            columns = GridCells.Adaptive(300.dp),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(state.channels) { index, channel ->
                val (current, next) = remember(state.guide, channel, now) {
                    state.guide?.nowAndNext(channel, now) ?: (null to null)
                }
                ChannelRow(
                    channel, current, next, now,
                    modifier = Modifier
                        .then(if (index == target) Modifier.focusRequester(channelFocus) else Modifier)
                        .onFocusChanged { if (it.isFocused) onFocus(index) },
                    rowModifier = Modifier.onPreviewKeyEvent { event ->
                        // Down on the last row would jump out of the list and into the side bar
                        val items = grid.layoutInfo.visibleItemsInfo
                        val last = items.lastOrNull()
                        event.key == Key.DirectionDown && last?.index == state.channels.lastIndex &&
                                items.firstOrNull { it.index == index }?.row == last.row
                    },
                    favourite = channel.key in state.saved.favourites,
                    onFavourite = { onFavourite(channel) },
                    onClick = { onPlay(index) }
                )
            }
        }
    }

    @Composable
    private fun ChannelRow(
        channel: LiveChannel,
        current: Programme?,
        next: Programme?,
        now: Long,
        modifier: Modifier,
        rowModifier: Modifier,
        favourite: Boolean,
        onFavourite: () -> Unit,
        onClick: () -> Unit
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = rowModifier) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .height(76.dp)
                    .then(modifier)
                    .focusOutline()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .clickable(onClick = onClick)
                    .padding(horizontal = 10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface)
                ) {
                    // Stays visible when there is no logo, or it does not load
                    Text(
                        text = channel.name.trim().take(1).uppercase(),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (channel.logo?.startsWith("https://", ignoreCase = true) == true) {
                        AsyncImage(
                            model = channel.logo,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = channel.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (current != null) {
                        Text(
                            text = current.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        LinearProgressIndicator(
                            progress = {
                                ((now - current.start).toFloat() / (current.stop - current.start).coerceAtLeast(1))
                                    .coerceIn(0f, 1f)
                            },
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surface,
                            drawStopIndicator = {},
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).height(3.dp)
                        )
                    }
                    val below = if (next != null) stringResource(R.string.live_next, next.title)
                    else if (current == null) channel.group else null
                    if (below != null) {
                        Text(
                            text = below,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            IconAction(
                icon = if (favourite) R.drawable.ic_baseline_favorite_24 else R.drawable.ic_baseline_favorite_border_24,
                label = stringResource(
                    if (favourite) R.string.live_remove_favourite else R.string.live_add_favourite
                ),
                tint = favourite,
                onClick = onFavourite
            )
        }
    }

    @Composable
    private fun Message(title: String, text: String, button: String?, onClick: () -> Unit) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(30.dp)
        ) {
            Icon(
                painter = painterResource(R.drawable.fox_live_tv),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(56.dp)
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (button != null) {
                Spacer(Modifier.height(16.dp))
                WhiteButton(text = button, onClick = onClick)
            }
        }
    }

    @Composable
    private fun AddDialog(model: LiveTvViewModel, onDismiss: () -> Unit) {
        val context = LocalContext.current
        val defaultName = stringResource(R.string.live_default_name)
        var name by rememberSaveable { mutableStateOf("") }
        var url by rememberSaveable { mutableStateOf("") }
        var guide by rememberSaveable { mutableStateOf("") }
        var invalid by rememberSaveable { mutableStateOf(false) }

        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri == null) return@rememberLauncherForActivityResult
            val fileName = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()?.substringBeforeLast(".")
            model.addFile(name.ifBlank { fileName ?: defaultName }, uri, guide)
            onDismiss()
        }

        AlertDialog(
            containerColor = MaterialTheme.colorScheme.background,
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.live_add_playlist)) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    BlackTextField(
                        value = url,
                        placeHolder = stringResource(R.string.live_link_hint),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth()
                    ) { url = it; invalid = false }
                    if (invalid) {
                        Text(
                            text = stringResource(R.string.live_link_invalid),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    BlackTextField(
                        value = name,
                        placeHolder = stringResource(R.string.live_name_hint),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    ) { name = it }
                    BlackTextField(
                        value = guide,
                        placeHolder = stringResource(R.string.live_guide_hint),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth()
                    ) { guide = it }
                    BlackButton(
                        text = stringResource(R.string.live_from_file),
                        onClick = { picker.launchSafe(arrayOf("*/*")) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                WhiteButton(text = stringResource(R.string.live_add), onClick = {
                    val link = url.trim()
                    val host = runCatching { Uri.parse(link).host }.getOrNull()
                    if (Uri.parse(link).scheme?.lowercase() !in setOf("http", "https") || host.isNullOrBlank()) {
                        invalid = true
                    } else {
                        model.addLink(name.ifBlank { host }, link, guide)
                        onDismiss()
                    }
                })
            },
            dismissButton = { BlackButton(text = stringResource(R.string.cancel), onClick = onDismiss) }
        )
    }

    @Composable
    private fun PlaylistsDialog(
        state: LiveTvState,
        model: LiveTvViewModel,
        onAdd: () -> Unit,
        onDismiss: () -> Unit
    ) {
        var deleting by remember { mutableStateOf<LivePlaylist?>(null) }
        deleting?.let { playlist ->
            ActionDialog(
                title = stringResource(R.string.live_delete_title, playlist.name),
                text = stringResource(R.string.live_delete_text),
                confirmText = stringResource(R.string.delete),
                dismissText = stringResource(R.string.cancel),
                dismiss = { deleting = null },
                confirm = {
                    model.delete(playlist)
                    deleting = null
                }
            )
            return
        }
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.background,
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.live_playlists)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    state.saved.playlists.forEach { playlist ->
                        val selected = playlist.id == state.playlist?.id
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = playlist.name,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .focusOutline()
                                    .clickable {
                                        model.select(playlist)
                                        onDismiss()
                                    }
                                    .padding(12.dp)
                            )
                            if (selected && playlist.url != null) {
                                IconAction(R.drawable.autorenew_24px, stringResource(R.string.live_refresh)) {
                                    model.load(refresh = true)
                                    onDismiss()
                                }
                            }
                            IconAction(R.drawable.delete_24px, stringResource(R.string.delete)) {
                                deleting = playlist
                            }
                        }
                    }
                }
            },
            confirmButton = { WhiteButton(text = stringResource(R.string.live_add_playlist), onClick = onAdd) },
            dismissButton = { BlackButton(text = stringResource(R.string.fox_close), onClick = onDismiss) }
        )
    }
}
