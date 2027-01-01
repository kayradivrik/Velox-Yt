package com.velox.studio.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.velox.studio.core.LyricsEngine
import com.velox.studio.core.VeloxLog
import com.velox.studio.data.LibraryTrack
import java.io.File

enum class LibrarySortMode {
    NEWEST,
    TITLE_AZ,
    ARTIST_AZ
}

fun sortLibraryTracks(tracks: List<LibraryTrack>, mode: LibrarySortMode): List<LibraryTrack> {
    return when (mode) {
        LibrarySortMode.NEWEST -> tracks.sortedByDescending { it.addedAtEpochMs }
        LibrarySortMode.TITLE_AZ -> tracks.sortedBy { t ->
            LyricsEngine.cleanDisplayMetadata(t.title, t.artist).first.lowercase()
        }
        LibrarySortMode.ARTIST_AZ -> tracks.sortedWith(
            compareBy<LibraryTrack> { t ->
                LyricsEngine.cleanDisplayMetadata(t.title, t.artist).second.lowercase()
            }.thenBy { t ->
                LyricsEngine.cleanDisplayMetadata(t.title, t.artist).first.lowercase()
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: VeloxViewModel,
    strings: UiStrings,
    onAddToPlaylist: (LibraryTrack) -> Unit,
    onOpenStats: () -> Unit = {},
    onOpenVideo: (LibraryTrack) -> Unit = {},
    onOpenArtist: (String) -> Unit = {}
) {
    val pal = LocalVeloxPalette.current
    val view = LocalView.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    val playback by viewModel.playerController.state.collectAsState()
    val tracks by viewModel.libraryStore.tracks.collectAsState()
    val likedIds by viewModel.libraryStore.likedIds.collectAsState()
    val playlists by viewModel.libraryStore.playlists.collectAsState()

    val isEnglish = settings.language == "en"
    val activeVideoId = playback.currentTrack?.videoId.orEmpty()

    var subTab by remember { mutableIntStateOf(0) } // 0=Music, 1=Liked, 2=Playlists, 3=Videos
    var sortMode by remember { mutableStateOf(LibrarySortMode.NEWEST) }
    var selectedPlaylistId by remember { mutableStateOf<String?>(null) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var showImportPlaylist by remember { mutableStateOf(false) }
    var importPlName by remember { mutableStateOf("") }
    var importPlText by remember { mutableStateOf("") }
    var importAutoDownload by remember { mutableStateOf(false) }
    var playlistPendingDelete by remember { mutableStateOf<com.velox.studio.data.UserPlaylist?>(null) }
    var newPlaylistName by remember { mutableStateOf("") }
    var filterQuery by remember { mutableStateOf("") }
    var showSearchBar by remember { mutableStateOf(false) }
    val textImportState by viewModel.textImportState.collectAsState()
    val libContext = LocalContext.current

    val libScope = androidx.compose.runtime.rememberCoroutineScope()
    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            libScope.launch {
                val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        libContext.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                            val buf = CharArray(40_000)
                            val n = reader.read(buf)
                            if (n > 0) String(buf, 0, n) else ""
                        }
                    }.getOrNull()
                }
                if (!text.isNullOrBlank()) importPlText = text
            }
        }
    }

    BackHandler(enabled = subTab == 2 && selectedPlaylistId != null) {
        selectedPlaylistId = null
    }

    fun matchesFilter(t: LibraryTrack): Boolean {
        val q = filterQuery.trim()
        return q.isBlank() || t.title.contains(q, ignoreCase = true) || t.artist.contains(q, ignoreCase = true)
    }

    val audioTracks = remember(tracks, filterQuery, sortMode) {
        sortLibraryTracks(tracks.filter { !it.isVideo && matchesFilter(it) }, sortMode)
    }
    val likedTracks = remember(tracks, likedIds, filterQuery, sortMode) {
        sortLibraryTracks(
            tracks.filter { !it.isVideo && likedIds.contains(it.videoId) && matchesFilter(it) }
                .distinctBy { it.videoId },
            sortMode
        )
    }
    val videoTracks = remember(tracks, filterQuery, sortMode) {
        sortLibraryTracks(tracks.filter { it.isVideo && matchesFilter(it) }, sortMode)
    }
    val tracksById = remember(tracks) { tracks.associateBy { it.id } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bgCanvas)
    ) {
        // Spotify-grade Clean Flat Header + Toggleable Search + Sub-tabs
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(pal.bgCanvas)
                .padding(horizontal = 18.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.navLibrary,
                    color = pal.textPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (subTab != 2) {
                        IconButton(
                            onClick = {
                                VeloxHaptics.tick(view)
                                showSearchBar = !showSearchBar
                                if (!showSearchBar) filterQuery = ""
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = if (showSearchBar) Icons.Rounded.Close else Icons.Rounded.Search,
                                contentDescription = null,
                                tint = if (showSearchBar) pal.accentBg else pal.textPrimary,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            VeloxHaptics.tick(view)
                            onOpenStats()
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Rounded.BarChart, contentDescription = "Wrapped", tint = pal.textPrimary, modifier = Modifier.size(21.dp))
                    }
                    if (subTab == 2) {
                        IconButton(
                            onClick = {
                                VeloxHaptics.tick(view)
                                viewModel.resetTextPlaylistImport()
                                showImportPlaylist = true
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Rounded.FileUpload, contentDescription = null, tint = pal.textPrimary, modifier = Modifier.size(20.dp))
                        }
                        IconButton(
                            onClick = {
                                VeloxHaptics.tick(view)
                                showCreatePlaylist = true
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = strings.newPlaylist, tint = pal.accentBg, modifier = Modifier.size(24.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            val tabs = listOf(strings.libMusic, strings.libLiked, strings.libPlaylists, strings.libVideos)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(tabs) { idx, label ->
                    val active = subTab == idx
                    Text(
                        text = label,
                        color = if (active) pal.accentFg else pal.textPrimary.copy(alpha = 0.85f),
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (active) pal.accentBg else pal.bgSurfaceElevated)
                            .clickable {
                                VeloxHaptics.tick(view)
                                subTab = idx
                                selectedPlaylistId = null
                            }
                            .padding(horizontal = 15.dp, vertical = 7.dp)
                    )
                }
            }
            if (subTab != 2 && showSearchBar) {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    placeholder = { Text(strings.filterLibraryHint, color = pal.textMuted, fontSize = 13.sp) },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Rounded.Search, null, tint = pal.textMuted, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (filterQuery.isNotEmpty()) {
                            IconButton(onClick = { filterQuery = "" }) {
                                Icon(Icons.Rounded.Close, null, tint = pal.textMuted, modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = pal.bgSurface,
                        unfocusedContainerColor = pal.bgSurface,
                        focusedBorderColor = pal.accentBg,
                        unfocusedBorderColor = Color.Transparent,
                        focusedTextColor = pal.textPrimary,
                        unfocusedTextColor = pal.textPrimary
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (subTab != 2) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val sortOptions = listOf(
                        LibrarySortMode.NEWEST to strings.sortNewest,
                        LibrarySortMode.TITLE_AZ to strings.sortTitleAZ,
                        LibrarySortMode.ARTIST_AZ to strings.sortArtistAZ
                    )
                    sortOptions.forEach { (mode, label) ->
                        val active = sortMode == mode
                        Text(
                            text = label,
                            color = if (active) pal.textPrimary else pal.textMuted,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (active) pal.bgSurfaceElevated else Color.Transparent)
                                .clickable {
                                    VeloxHaptics.tick(view)
                                    sortMode = mode
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        when (subTab) {
            0 -> TrackCollectionView(
                tracks = audioTracks,
                likedIds = likedIds,
                activeVideoId = activeVideoId,
                emptyMessage = strings.noOfflineMusic,
                strings = strings,
                onPlay = { t -> viewModel.playLibraryTrack(t, audioTracks) },
                onShuffleAll = {
                    if (audioTracks.isNotEmpty()) {
                        val shuffled = audioTracks.shuffled()
                        viewModel.playLibraryTrack(shuffled.first(), shuffled)
                    }
                },
                onToggleLike = { viewModel.toggleLikeWithSmartSync(it) },
                onAddToPlaylist = onAddToPlaylist,
                onOpenArtist = onOpenArtist,
                onDelete = { viewModel.deleteTrackWithUndo(it) }
            )
            1 -> TrackCollectionView(
                tracks = likedTracks,
                likedIds = likedIds,
                activeVideoId = activeVideoId,
                emptyMessage = strings.noLikedYet,
                strings = strings,
                onPlay = { t -> viewModel.playLibraryTrack(t, likedTracks) },
                onShuffleAll = {
                    if (likedTracks.isNotEmpty()) {
                        val shuffled = likedTracks.shuffled()
                        viewModel.playLibraryTrack(shuffled.first(), shuffled)
                    }
                },
                onToggleLike = { viewModel.toggleLikeWithSmartSync(it) },
                onAddToPlaylist = onAddToPlaylist,
                onOpenArtist = onOpenArtist,
                onDelete = { viewModel.deleteTrackWithUndo(it) }
            )
            2 -> {
                val openPl = playlists.find { it.id == selectedPlaylistId }
                if (openPl != null) {
                    val plTracks = remember(openPl.trackIds, tracksById) {
                        openPl.trackIds.distinct().mapNotNull { id -> tracksById[id] }
                    }
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "← ${openPl.name} (${plTracks.size})",
                                color = pal.textPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { selectedPlaylistId = null }
                            )
                            TextButton(onClick = { playlistPendingDelete = openPl }) {
                                Text(strings.delete, color = pal.danger, fontSize = 12.sp)
                            }
                        }
                        TrackCollectionView(
                            tracks = plTracks,
                            likedIds = likedIds,
                            activeVideoId = activeVideoId,
                            emptyMessage = strings.noOfflineMusic,
                            strings = strings,
                            onPlay = { t -> viewModel.playLibraryTrack(t, plTracks) },
                            onShuffleAll = {
                                if (plTracks.isNotEmpty()) {
                                    val sh = plTracks.shuffled()
                                    viewModel.playLibraryTrack(sh.first(), sh)
                                }
                            },
                            onToggleLike = { viewModel.toggleLikeWithSmartSync(it) },
                            onAddToPlaylist = onAddToPlaylist,
                            onOpenArtist = onOpenArtist,
                            onDelete = { viewModel.libraryStore.removeTrackFromPlaylist(openPl.id, it.id) }
                        )
                    }
                } else if (playlists.isEmpty()) {
                    EmptyHintBox(strings.noPlaylistsYet)
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(playlists.distinctBy { it.id }, key = { it.id }) { pl ->
                            val plMemberTracks = remember(pl.trackIds, tracksById) {
                                pl.trackIds.mapNotNull { tracksById[it] }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(pal.bgSurface)
                                    .clickable { selectedPlaylistId = pl.id }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PlaylistMosaicCover(tracks = plMemberTracks, size = 54.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = pl.name,
                                        color = pal.textPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (isEnglish) "${plMemberTracks.size} tracks" else "${plMemberTracks.size} şarkı",
                                        color = pal.textSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                                IconButton(onClick = {
                                    VeloxHaptics.tick(view)
                                    playlistPendingDelete = pl
                                }) {
                                    Icon(Icons.Rounded.DeleteOutline, null, tint = pal.textMuted)
                                }
                            }
                        }
                    }
                }
            }
            3 -> TrackCollectionView(
                tracks = videoTracks,
                likedIds = likedIds,
                activeVideoId = "",
                showShuffle = false,
                emptyMessage = strings.noVideosYet,
                strings = strings,
                onPlay = { t -> onOpenVideo(t) },
                onShuffleAll = {},
                onToggleLike = { viewModel.toggleLikeWithSmartSync(it) },
                onAddToPlaylist = onAddToPlaylist,
                onDelete = { viewModel.deleteTrackWithUndo(it) }
            )
        }
    }

    // Spotify / Text / .m3u Quick Playlist Importer Bottom Sheet
    if (showImportPlaylist) {
        val impSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = {
                if (!textImportState.running) {
                    showImportPlaylist = false
                    viewModel.resetTextPlaylistImport()
                }
            },
            sheetState = impSheetState,
            containerColor = pal.bgSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isEnglish) "Import Song List" else "Liste Aktar (Spotify / .m3u)",
                        color = pal.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (!textImportState.running) {
                        Text(
                            text = if (isEnglish) "Pick .txt/.m3u" else ".txt / .m3u Seç",
                            color = pal.accentBg,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(pal.accentBg.copy(alpha = 0.12f))
                                .clickable { importFileLauncher.launch(arrayOf("text/*", "audio/x-mpegurl", "*/*")) }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                when {
                    textImportState.running -> {
                        val frac = if (textImportState.total > 0) {
                            textImportState.processed.toFloat() / textImportState.total.toFloat()
                        } else 0f
                        Text(
                            text = if (isEnglish) "Matching on YouTube Music (${textImportState.processed}/${textImportState.total})..."
                            else "YouTube Music'te eşleştiriliyor (${textImportState.processed}/${textImportState.total})...",
                            color = pal.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        if (textImportState.currentLabel.isNotBlank()) {
                            Text(
                                text = textImportState.currentLabel,
                                color = pal.textMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        LinearProgressIndicator(
                            progress = { frac.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                            color = pal.accentBg,
                            trackColor = pal.border
                        )
                    }
                    textImportState.completed -> {
                        val count = textImportState.matchedItems.size
                        Text(
                            text = if (isEnglish) "Matched $count of ${textImportState.total} songs and created your playlist!"
                            else "${textImportState.total} satırdan $count şarkı eşleştirildi ve çalma listen oluşturuldu!",
                            color = pal.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(pal.bgSurfaceElevated)
                                    .clickable {
                                        showImportPlaylist = false
                                        viewModel.resetTextPlaylistImport()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(if (isEnglish) "Done" else "Tamam", color = pal.textPrimary, fontWeight = FontWeight.Medium)
                            }
                            if (textImportState.matchedItems.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(pal.accentBg)
                                        .clickable {
                                            viewModel.playSearchItem(textImportState.matchedItems.first(), textImportState.matchedItems)
                                            showImportPlaylist = false
                                            viewModel.resetTextPlaylistImport()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(strings.playAll, color = pal.accentFg, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                    else -> {
                        OutlinedTextField(
                            value = importPlName,
                            onValueChange = { importPlName = it },
                            placeholder = { Text(strings.playlistNameHint, color = pal.textMuted, fontSize = 13.sp) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = pal.bgSurfaceElevated,
                                unfocusedContainerColor = pal.bgSurfaceElevated,
                                focusedBorderColor = pal.accentBg,
                                unfocusedBorderColor = Color.Transparent,
                                focusedTextColor = pal.textPrimary,
                                unfocusedTextColor = pal.textPrimary
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = importPlText,
                            onValueChange = { importPlText = it },
                            placeholder = {
                                Text(
                                    text = if (isEnglish) "Kayra - Mesela Yani\nNirvana - Smells Like Teen Spirit\n(or paste Spotify CSV / .m3u)"
                                    else "Kayra - Mesela Yani\nPilli Bebek - Bak\n(veya Spotify CSV / .m3u yapıştır)",
                                    color = pal.textMuted,
                                    fontSize = 12.sp
                                )
                            },
                            minLines = 4,
                            maxLines = 7,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = pal.bgSurfaceElevated,
                                unfocusedContainerColor = pal.bgSurfaceElevated,
                                focusedBorderColor = pal.accentBg,
                                unfocusedBorderColor = Color.Transparent,
                                focusedTextColor = pal.textPrimary,
                                unfocusedTextColor = pal.textPrimary
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isEnglish) "Also download offline (M4A)" else "Eşleşenleri çevrimdışı indir (M4A)",
                                color = pal.textSecondary,
                                fontSize = 13.sp
                            )
                            Switch(
                                checked = importAutoDownload,
                                onCheckedChange = { importAutoDownload = it },
                                colors = SwitchDefaults.colors(checkedThumbColor = pal.accentFg, checkedTrackColor = pal.accentBg)
                            )
                        }
                        if (textImportState.error.isNotBlank()) {
                            Text(textImportState.error, color = pal.danger, fontSize = 12.sp)
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(pal.accentBg)
                                .clickable {
                                    VeloxHaptics.confirm(view)
                                    viewModel.startTextPlaylistImport(
                                        playlistName = importPlName.ifBlank { if (isEnglish) "Imported Playlist" else "Aktarılan Liste" },
                                        rawText = importPlText,
                                        downloadOffline = importAutoDownload
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isEnglish) "Match & Import Playlist" else "Eşleştir & Liste Oluştur",
                                color = pal.accentFg,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }

    // Sleek Bottom Sheet: Create Playlist (replaces legacy AlertDialog)
    if (showCreatePlaylist) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showCreatePlaylist = false },
            sheetState = sheetState,
            containerColor = pal.bgSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = strings.newPlaylist,
                    color = pal.textPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    placeholder = { Text(strings.playlistNameHint, color = pal.textMuted) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = pal.bgSurfaceElevated,
                        unfocusedContainerColor = pal.bgSurfaceElevated,
                        focusedBorderColor = pal.accentBg,
                        unfocusedBorderColor = Color.Transparent,
                        focusedTextColor = pal.textPrimary,
                        unfocusedTextColor = pal.textPrimary,
                        cursorColor = pal.accentBg
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(pal.bgSurfaceElevated)
                            .clickable { showCreatePlaylist = false },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(strings.cancel, color = pal.textSecondary, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(pal.accentBg)
                            .clickable {
                                if (newPlaylistName.isNotBlank()) {
                                    VeloxHaptics.confirm(view)
                                    viewModel.libraryStore.createPlaylist(newPlaylistName)
                                    newPlaylistName = ""
                                    showCreatePlaylist = false
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(strings.create, color = pal.accentFg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }

    // Safe Playlist Delete Confirmation Bottom Sheet (prevents accidental 1-tap wipe)
    playlistPendingDelete?.let { pl ->
        val delSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { playlistPendingDelete = null },
            sheetState = delSheetState,
            containerColor = pal.bgSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (isEnglish) "Delete \"${pl.name}\"?" else "\"${pl.name}\" silinsin mi?",
                    color = pal.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isEnglish) "Your offline songs stay safely in your Library." else "Çevrimdışı şarkıların Kitaplıkta güvende kalır, sadece bu liste silinir.",
                    color = pal.textSecondary,
                    fontSize = 13.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(pal.bgSurfaceElevated)
                            .clickable { playlistPendingDelete = null },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(strings.cancel, color = pal.textSecondary, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(pal.danger)
                            .clickable {
                                VeloxHaptics.remove(view)
                                viewModel.libraryStore.deletePlaylist(pl.id)
                                if (selectedPlaylistId == pl.id) selectedPlaylistId = null
                                playlistPendingDelete = null
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(strings.delete, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@Composable
private fun TrackCollectionView(
    tracks: List<LibraryTrack>,
    likedIds: Set<String>,
    activeVideoId: String = "",
    showShuffle: Boolean = true,
    emptyMessage: String,
    strings: UiStrings,
    onPlay: (LibraryTrack) -> Unit,
    onShuffleAll: () -> Unit,
    onToggleLike: (LibraryTrack) -> Unit,
    onAddToPlaylist: (LibraryTrack) -> Unit,
    onOpenArtist: (String) -> Unit = {},
    onDelete: (LibraryTrack) -> Unit
) {
    val pal = LocalVeloxPalette.current
    val rowView = LocalView.current
    if (tracks.isEmpty()) {
        EmptyHintBox(emptyMessage)
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 12.dp, bottom = 92.dp)
    ) {
        if (showShuffle) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(pal.accentBg)
                            .clickable { onPlay(tracks.first()) }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = pal.accentFg, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.playAll, color = pal.accentFg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(pal.bgSurface)
                            .border(1.dp, pal.border, RoundedCornerShape(10.dp))
                            .clickable { onShuffleAll() }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Shuffle, null, tint = pal.textPrimary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.shuffle, color = pal.textPrimary, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                    }
                }
            }
        }

        items(tracks, key = { it.id }) { track ->
            val liked = likedIds.contains(track.videoId)
            val isNowPlaying = activeVideoId.isNotBlank() && activeVideoId == track.videoId && !track.isVideo
            val (cleanTitle, cleanArtist) = remember(track.title, track.artist) {
                LyricsEngine.cleanDisplayMetadata(track.title, track.artist)
            }
            val coverModel: Any = remember(track.localCoverPath, track.thumbnailUrl) {
                track.localCoverPath.takeIf { it.isNotBlank() && File(it).exists() }
                    ?.let { File(it) } ?: track.thumbnailUrl
            }
            var menuExpanded by remember(track.id) { mutableStateOf(false) }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPlay(track) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(pal.bgInput)
                ) {
                    AsyncImage(
                        model = coverModel,
                        contentDescription = cleanTitle,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .scale(1.34f)
                    )
                    if (isNowPlaying) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.45f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.GraphicEq, null, tint = pal.accentBg, modifier = Modifier.size(22.dp))
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = cleanTitle,
                        color = when {
                            track.isMissing -> pal.textMuted
                            isNowPlaying -> pal.accentBg
                            else -> pal.textPrimary
                        },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    val sizeText = formatBytes(track.fileSizeBytes)
                    val metaTail = when {
                        track.isMissing -> " · ${strings.badgeMissing}"
                        track.isUntagged -> " · ${strings.badgeUntagged}"
                        track.isVideo -> " · ${track.qualityLabel} · $sizeText"
                        sizeText != "—" -> " · $sizeText"
                        else -> ""
                    }
                    Text(
                        text = "$cleanArtist$metaTail",
                        color = if (track.isMissing) pal.danger else pal.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = {
                    VeloxHaptics.confirm(rowView)
                    onToggleLike(track)
                }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = null,
                        tint = if (liked) pal.accentBg else pal.textMuted,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.MoreVert, null, tint = pal.textMuted, modifier = Modifier.size(19.dp))
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = pal.bgSurfaceElevated
                    ) {
                        if (!track.isVideo && cleanArtist.isNotBlank()) {
                            DropdownMenuItem(
                                text = { Text(cleanArtist, color = pal.textPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingIcon = { Icon(Icons.Rounded.Person, null, tint = pal.accentBg, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    onOpenArtist(cleanArtist)
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(strings.addToPlaylist, color = pal.textPrimary, fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Rounded.PlaylistAdd, null, tint = pal.textSecondary, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                menuExpanded = false
                                onAddToPlaylist(track)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(strings.delete, color = pal.danger, fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = pal.danger, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                menuExpanded = false
                                onDelete(track)
                            }
                        )
                    }
                }
            }
            HorizontalDivider(
                color = pal.border.copy(alpha = 0.4f),
                thickness = 0.5.dp,
                modifier = Modifier.padding(start = 80.dp, end = 16.dp)
            )
        }
    }
}

@Composable
private fun PlaylistMosaicCover(
    tracks: List<LibraryTrack>,
    size: Dp = 54.dp
) {
    val pal = LocalVeloxPalette.current
    val covers: List<Any> = remember(tracks) {
        tracks.take(4).mapNotNull { t ->
            t.localCoverPath.takeIf { it.isNotBlank() && File(it).exists() }?.let { File(it) }
                ?: t.thumbnailUrl.takeIf { it.isNotBlank() }
        }
    }

    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(pal.bgSurfaceElevated),
        contentAlignment = Alignment.Center
    ) {
        when {
            covers.isEmpty() -> {
                Icon(Icons.Rounded.QueueMusic, null, tint = pal.accentBg, modifier = Modifier.size(24.dp))
            }
            covers.size < 4 -> {
                AsyncImage(
                    model = covers.first(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().scale(1.34f)
                )
            }
            else -> {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        Box(modifier = Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(0.dp))) {
                            AsyncImage(model = covers[0], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().scale(1.34f))
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(0.dp))) {
                            AsyncImage(model = covers[1], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().scale(1.34f))
                        }
                    }
                    Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        Box(modifier = Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(0.dp))) {
                            AsyncImage(model = covers[2], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().scale(1.34f))
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(0.dp))) {
                            AsyncImage(model = covers[3], contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().scale(1.34f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyHintBox(text: String) {
    val pal = LocalVeloxPalette.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(36.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Rounded.LibraryMusic,
                contentDescription = null,
                tint = pal.textMuted.copy(alpha = 0.45f),
                modifier = Modifier.size(36.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = text,
                color = pal.textSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                lineHeight = 20.sp
            )
        }
    }
}
