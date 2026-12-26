package com.mochy.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.mochy.android.ui.MochyApp
import com.mochy.android.ui.MochyViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: MochyViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleViewIntent(intent)

        val audioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        setContent {
            val state by viewModel.state.collectAsState()
            var hasPermission by remember {
                mutableStateOf(
                    ContextCompat.checkSelfPermission(this, audioPermission) == PackageManager.PERMISSION_GRANTED,
                )
            }

            val permLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions(),
            ) { results ->
                hasPermission = results[audioPermission] == true
                if (hasPermission) viewModel.scanLibrary()
            }

            val filePicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument(),
            ) { uri: Uri? ->
                if (uri != null) {
                    runCatching {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    viewModel.openAndPlayUri(uri)
                }
            }

            LaunchedEffect(Unit) {
                if (hasPermission) {
                    viewModel.scanLibrary()
                }
            }

            MochyApp(
                state = state,
                hasAudioPermission = hasPermission,
                onRequestPermission = {
                    val perms = buildList {
                        add(audioPermission)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }.toTypedArray()
                    permLauncher.launch(perms)
                },
                onRescan = {
                    if (hasPermission) viewModel.scanLibrary()
                },
                onPickFile = {
                    filePicker.launch(arrayOf("audio/*"))
                },
                onPlayTracks = viewModel::playTracks,
                onPlayPause = viewModel::playPause,
                onSeek = viewModel::seekTo,
                onNext = viewModel::next,
                onPrevious = viewModel::previous,
                onToggleShuffle = viewModel::toggleShuffle,
                onCycleRepeat = viewModel::cycleRepeatMode,
                onSearchChange = viewModel::setSearchQuery,
                onSearchYouTube = viewModel::searchYouTube,
                onRefreshYouTube = { viewModel.refreshYouTube() },
                onWebViewCookies = viewModel::onWebViewCookiesCaptured,
                onSignOutYouTube = viewModel::signOutYouTube,
                onOpenPlaylist = viewModel::openOnlinePlaylist,
                onClosePlaylist = viewModel::closeOnlinePlaylist,
                onAdjustLyricOffset = viewModel::adjustLyricOffset,
                onResetLyricOffset = viewModel::resetLyricOffset,
                onRefetchLyrics = viewModel::refetchLyrics,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleViewIntent(intent)
    }

    private fun handleViewIntent(intent: Intent?) {
        val data = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return
        viewModel.openAndPlayUri(data)
    }
}
