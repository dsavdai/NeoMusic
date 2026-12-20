package com.elsterlee.neomusic

import android.app.Application
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

enum class Tab(val title: String) { HOME("主页"), LIBRARY("资料库"), SEARCH("搜索") }

sealed interface Page {
    data object Account : Page
    data object Login : Page
    data class Notice(val title: String, val asset: String) : Page
    data class Groups(val albums: Boolean) : Page
    data class Collection(val title: String, val source: Source, val id: Long = 0, val artwork: String? = null) : Page
}

enum class Source { SONGS, FAVORITES, HISTORY, DAILY, PLAYLIST, ALBUM, ARTIST, ONLINE_LIST, ONLINE_ARTIST }

sealed interface Sheet {
    data object Import : Sheet
    data class Menu(val track: Track, val playlist: String? = null) : Sheet
    data class AddTo(val track: Track) : Sheet
    data class Create(val track: Track? = null) : Sheet
    data class Delete(val name: String) : Sheet
    data class Forget(val track: Track) : Sheet
    data object Logout : Sheet
}

suspend fun <T> loadRemote(request: () -> T): Result<T> = try {
    Result.success(runInterruptible(Dispatchers.IO) { request() })
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

class MusicModel(application: Application) : AndroidViewModel(application) {
    val playback = Playback(application)
    val library = Library(application)
    val messages = Channel<String>(Channel.BUFFERED)
    var tab by mutableStateOf(Tab.HOME)
        private set
    private val stack = mutableStateListOf<Page>()
    val page get() = stack.lastOrNull()
    var playerVisible by mutableStateOf(false)
    var sheet by mutableStateOf<Sheet?>(null)
    var importing by mutableStateOf(false)
        private set
    var lyricsTarget: Track? = null
    var lyricsVersion by mutableIntStateOf(0)
    var profile by mutableStateOf<Profile?>(null)
        private set
    var checking by mutableStateOf(false)
        private set
    var loginError by mutableStateOf<String?>(null)
        private set
    var daily by mutableStateOf<Result<List<Track>>?>(null)
        private set
    var playlists by mutableStateOf<Result<List<CloudList>>?>(null)
        private set
    var userLists by mutableStateOf<Result<List<CloudList>>?>(null)
        private set
    var query by mutableStateOf("")
        private set
    var results by mutableStateOf<Result<List<Track>>?>(null)
        private set
    private var searchJob: Job? = null
    private var homeJob: Job? = null

    private var started = false

    // Leave the main thread free for the first screen before binding the foreground service.
    fun start() {
        if (started) return
        started = true
        playback.connect()
        refresh()
        verifyLogin(false) // Cloud.profile checks the WebView session on Dispatchers.IO.
    }

    init {
        viewModelScope.launch {
            playback.state.filter { it.playing && !it.buffering }
                .mapNotNull { it.track }.distinctUntilChangedBy { it.id }
                .collect { track -> edit { remember(track) } }
        }
        viewModelScope.launch {
            playback.state.map { it.error }.distinctUntilChanged().filterNotNull().collect {
                if (!playerVisible) message(it)
            }
        }
    }

    fun select(target: Tab) {
        stack.clear()
        tab = target
        playerVisible = false
    }

    fun open(page: Page) {
        playerVisible = false
        if (page == Page.Login) loginError = null
        if (this.page != page) stack.add(page)
    }

    fun back() {
        when {
            playerVisible -> playerVisible = false
            stack.isNotEmpty() -> stack.removeAt(stack.lastIndex)
            tab != Tab.HOME -> select(Tab.HOME)
        }
    }

    fun message(text: String) { messages.trySend(text) }

    fun edit(success: String? = null, block: suspend Library.() -> Unit) {
        viewModelScope.launch {
            try {
                library.block()
                if (success != null) message(success)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message(if (e is IllegalArgumentException) e.message ?: "请检查输入内容" else "操作失败，请检查文件权限和可用空间")
            }
        }
    }

    fun import(files: List<Uri>, folder: Uri? = null) {
        if (importing || (files.isEmpty() && folder == null)) return
        importing = true
        edit {
            try {
                val count = if (folder == null) importFiles(files) else importFolder(folder)
                message(if (count > 0) "已导入或更新 $count 首歌曲" else "未找到可读取的音频文件")
                if (count > 0) select(Tab.LIBRARY)
            } finally {
                importing = false
            }
        }
    }

    fun refresh() {
        homeJob?.cancel()
        daily = null
        playlists = null
        userLists = null
        homeJob = viewModelScope.launch {
            launch { daily = loadRemote { Cloud.daily() } }
            launch { playlists = loadRemote { Cloud.recommendations() } }
            profile?.id?.let { uid -> launch { userLists = loadRemote { Cloud.userLists(uid) } } }
        }
    }

    fun search(value: String, immediate: Boolean = false) {
        query = value.take(120)
        val keyword = query.trim()
        searchJob?.cancel()
        results = null
        if (keyword.isEmpty()) return
        searchJob = viewModelScope.launch {
            if (!immediate) delay(450)
            results = loadRemote { Cloud.search(keyword) }
        }
    }

    fun verifyLogin(interactive: Boolean = true) {
        if (checking) return
        checking = true
        loginError = null
        viewModelScope.launch {
            val result = loadRemote { Cloud.profile() }
            checking = false
            val account = result.getOrNull()
            if (account != null) {
                profile = account
                if (page == Page.Login) back()
                refresh()
                if (query.isNotBlank()) search(query)
                if (interactive) message("已登录 " + account.name)
            } else if (interactive) {
                loginError = if (result.isFailure) "验证失败，请检查网络后重试" else "请先在官网完成登录，再轻点「完成」"
            }
        }
    }

    fun logout() {
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            profile = null
            select(Tab.HOME)
            search("")
            refresh()
            message("已退出登录")
        }
    }

    override fun onCleared() {
        playback.close()
        library.close()
        super.onCleared()
    }
}

fun LibraryState.songsFor(page: Page.Collection): List<Track> = when (page.source) {
    Source.FAVORITES -> favorites
    Source.HISTORY -> history
    Source.SONGS -> local
    Source.PLAYLIST -> playlists[page.title].orEmpty()
    Source.ALBUM -> local.filter { it.album.ifBlank { "未知专辑" } == page.title }
    Source.ARTIST -> local.filter { it.artist.ifBlank { "未知艺人" } == page.title }
    else -> emptyList()
}

fun List<Track>.matching(query: String): List<Track> {
    val term = query.trim()
    return if (term.isEmpty()) emptyList() else filter {
        it.title.contains(term, true) || it.artist.contains(term, true) || it.album.contains(term, true)
    }
}
