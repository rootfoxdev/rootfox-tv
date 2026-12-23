package com.lagradost.cloudstream3.ui.livetv

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lagradost.cloudstream3.mvvm.logError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface LiveFilter {
    data object All : LiveFilter
    data object Favourites : LiveFilter
    data object Recent : LiveFilter
    data class Group(val name: String) : LiveFilter
}

@Immutable
data class LiveTvState(
    val ready: Boolean = false,
    val saved: LiveSaved = LiveSaved(),
    val loading: Boolean = false,
    val error: String? = null,
    /** Set when a link needs plain HTTP and the user has to allow it */
    val askPlainHttp: String? = null,
    val groups: List<String> = emptyList(),
    val filter: LiveFilter = LiveFilter.All,
    val query: String = "",
    val channels: List<LiveChannel> = emptyList(),
    val total: Int = 0,
    val guide: Guide? = null,
) {
    val playlist: LivePlaylist?
        get() = saved.playlists.firstOrNull { it.id == saved.selected } ?: saved.playlists.firstOrNull()
}

@SuppressLint("StaticFieldLeak") // Only the application context
class LiveTvViewModel(private val context: Context) : ViewModel() {
    private val _state = MutableStateFlow(LiveTvState())
    val state: StateFlow<LiveTvState> = _state

    private var parsed: ParsedPlaylist? = null
    private var loadJob: Job? = null
    private var filterJob: Job? = null

    init {
        viewModelScope.launch {
            val saved = LiveTvRepository.read(context)
            _state.update { it.copy(ready = true, saved = saved) }
            load()
        }
    }

    /** Favourites and last watched can change while the player is open */
    fun onShown() {
        viewModelScope.launch {
            val saved = LiveTvRepository.read(context)
            _state.update { it.copy(saved = saved) }
            applyFilter()
        }
    }

    fun load(refresh: Boolean = false) {
        loadJob?.cancel()
        val playlist = _state.value.playlist ?: run {
            parsed = null
            _state.update { LiveTvState(ready = true, saved = it.saved) }
            return
        }
        loadJob = viewModelScope.launch {
            parsed = null
            _state.update {
                it.copy(loading = true, error = null, askPlainHttp = null, channels = emptyList(), guide = null)
            }
            try {
                val result = LiveTvRepository.channels(context, playlist, refresh)
                parsed = result
                val groups = withContext(Dispatchers.Default) {
                    result.channels.mapNotNull { it.group }.distinct()
                }
                _state.update { state ->
                    val filter = state.filter
                    state.copy(
                        loading = false,
                        groups = groups,
                        total = result.channels.size,
                        filter = if (filter is LiveFilter.Group && filter.name !in groups) LiveFilter.All else filter
                    )
                }
                applyFilter()

                // The channels work without it, so a broken guide is not worth an error
                try {
                    val guide = LiveTvRepository.guide(context, playlist, result, refresh)
                    _state.update { it.copy(guide = guide) }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    logError(t)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PlainHttpNotAllowed) {
                _state.update { it.copy(loading = false, askPlainHttp = e.url) }
            } catch (t: Throwable) {
                logError(t)
                _state.update { it.copy(loading = false, error = t.message ?: t.toString()) }
            }
        }
    }

    fun setFilter(filter: LiveFilter) {
        _state.update { it.copy(filter = filter) }
        applyFilter()
    }

    fun setQuery(query: String) {
        _state.update { it.copy(query = query) }
        applyFilter()
    }

    private fun applyFilter() {
        filterJob?.cancel()
        filterJob = viewModelScope.launch {
            val all = parsed?.channels ?: return@launch
            val state = _state.value
            val result = withContext(Dispatchers.Default) {
                val words = state.query.trim().split(" ").filter { it.isNotEmpty() }
                val list = when (val filter = state.filter) {
                    LiveFilter.All -> all
                    LiveFilter.Favourites -> all.filter { it.key in state.saved.favourites }
                    LiveFilter.Recent -> {
                        val order = state.saved.recent.withIndex().associate { it.value to it.index }
                        all.filter { it.key in order }.distinctBy { it.key }.sortedBy { order[it.key] }
                    }
                    is LiveFilter.Group -> all.filter { it.group == filter.name }
                }
                if (words.isEmpty()) list
                else list.filter { channel -> words.all { channel.name.contains(it, ignoreCase = true) } }
            }
            _state.update { it.copy(channels = result) }
        }
    }

    fun toggleFavourite(channel: LiveChannel) = change { saved ->
        saved.copy(
            favourites = if (channel.key in saved.favourites) saved.favourites - channel.key
            else saved.favourites + channel.key
        )
    }

    private fun change(then: () -> Unit = {}, block: (LiveSaved) -> LiveSaved) {
        viewModelScope.launch {
            val saved = LiveTvRepository.update(context, block)
            _state.update { it.copy(saved = saved) }
            applyFilter()
            then()
        }
    }

    fun select(playlist: LivePlaylist) = change({ load() }) { it.copy(selected = playlist.id) }

    fun addLink(name: String, url: String, guideUrl: String?) {
        val playlist = LivePlaylist(name = name, url = url.trim(), guideUrl = guideUrl?.trim()?.ifEmpty { null })
        add(playlist)
    }

    fun addFile(name: String, uri: Uri, guideUrl: String?) {
        val playlist = LivePlaylist(name = name, guideUrl = guideUrl?.trim()?.ifEmpty { null })
        viewModelScope.launch {
            try {
                LiveTvRepository.importFile(context, playlist.id, uri)
                add(playlist)
            } catch (t: Throwable) {
                logError(t)
                _state.update { it.copy(error = t.message ?: t.toString()) }
            }
        }
    }

    private fun add(playlist: LivePlaylist) = change({ load() }) {
        it.copy(playlists = it.playlists + playlist, selected = playlist.id)
    }

    fun delete(playlist: LivePlaylist) = change({
        LiveTvRepository.delete(context, playlist.id)
        load()
    }) { saved ->
        saved.copy(
            playlists = saved.playlists.filter { it.id != playlist.id },
            selected = saved.selected.takeIf { it != playlist.id }
        )
    }

    fun askPlainHttp(url: String?) = _state.update { it.copy(askPlainHttp = url) }
}
