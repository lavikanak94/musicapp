package com.mochy.android.ui

enum class BackAction {
    CLOSE_CREATE_PLAYLIST,
    CLOSE_WEB_LOGIN,
    CLOSE_QUALITY_DIALOG,
    CLOSE_CONTEXT_MENU,
    CLOSE_NP_SUBPAGE,
    CLOSE_NOW_PLAYING,
    CLOSE_ONLINE_PLAYLIST,
    CLOSE_LOCAL_PLAYLIST,
    CLOSE_ARTIST_PAGE,
    CLEAR_SEARCH_QUERY,
    SWITCH_TO_HOME,
    MOVE_TO_BACKGROUND,
}

data class BackNavSnapshot(
    val showCreatePlaylist: Boolean = false,
    val showWebLogin: Boolean = false,
    val qualityDialogOpen: Boolean = false,
    val contextMenuOpen: Boolean = false,
    val nowPlayingOpen: Boolean = false,
    val nowPlayingPage: String = "artwork",
    val hasOpenOnlinePlaylist: Boolean = false,
    val hasOpenLocalPlaylist: Boolean = false,
    val hasOpenArtistPage: Boolean = false,
    val activeTab: Int = 0,
    val searchQuery: String = "",
)

/**
 * Deterministic Android Back navigation priority:
 * 1. Topmost modal/dialog/sheet/login overlay
 * 2. Now Playing Lyrics/Queue -> Now Playing Artwork -> underlying screen
 * 3. Playlist detail pages & non-empty Search input
 * 4. Any non-Home top-level tab -> Home (tab 0)
 * 5. Already on clean top-level Home -> move task to background (never kill process)
 */
fun resolveBackAction(snapshot: BackNavSnapshot): BackAction = when {
    snapshot.showCreatePlaylist -> BackAction.CLOSE_CREATE_PLAYLIST
    snapshot.showWebLogin -> BackAction.CLOSE_WEB_LOGIN
    snapshot.qualityDialogOpen -> BackAction.CLOSE_QUALITY_DIALOG
    snapshot.contextMenuOpen -> BackAction.CLOSE_CONTEXT_MENU
    snapshot.nowPlayingOpen && snapshot.nowPlayingPage != "artwork" -> BackAction.CLOSE_NP_SUBPAGE
    snapshot.nowPlayingOpen -> BackAction.CLOSE_NOW_PLAYING
    snapshot.hasOpenOnlinePlaylist -> BackAction.CLOSE_ONLINE_PLAYLIST
    snapshot.hasOpenLocalPlaylist -> BackAction.CLOSE_LOCAL_PLAYLIST
    snapshot.hasOpenArtistPage -> BackAction.CLOSE_ARTIST_PAGE
    snapshot.activeTab == 1 && snapshot.searchQuery.isNotEmpty() -> BackAction.CLEAR_SEARCH_QUERY
    snapshot.activeTab != 0 -> BackAction.SWITCH_TO_HOME
    else -> BackAction.MOVE_TO_BACKGROUND
}
