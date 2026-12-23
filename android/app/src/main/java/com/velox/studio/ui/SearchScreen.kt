package com.velox.studio.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.velox.studio.BuildConfig
import com.velox.studio.core.YouTubeEngine
import com.velox.studio.data.LibraryTrack
import com.velox.studio.data.SearchItem
import java.io.File

@Composable
fun SearchScreen(
    viewModel: VeloxViewModel,
    strings: UiStrings
) {
    val pal = LocalVeloxPalette.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    val query by viewModel.searchQuery.collectAsState()
    val results by viewModel.searchResults.collectAsState()
    val isSearching by viewModel.isSearching.collectAsState()
    val error by viewModel.searchError.collectAsState()
    val tracks by viewModel.libraryStore.tracks.collectAsState()
    val recentSearches by viewModel.libraryStore.recentSearches.collectAsState()
    val recentlyPlayed by viewModel.libraryStore.recentlyPlayed.collectAsState()
    val selectedMoodId by viewModel.selectedMoodId.collectAsState()
    val discoverTracks by viewModel.discoverTracks.collectAsState()
    val isLoadingDiscover by viewModel.isLoadingDiscover.collectAsState()
    val discoverSubtitle by viewModel.discoverSubtitle.collectAsState()

    val downloadedIds = tracks.filter { !it.isVideo && !it.isMissing }.map { it.videoId }.toSet()
    val clipboard = LocalClipboardManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val isEnglish = settings.language == "en"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bgCanvas)
    ) {
        // Top VELOX Studio Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(pal.bgHeader)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(pal.accentBg),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "V",
                        color = pal.accentFg,
                        fontWeight = FontWeight.Black,
                        fontSize = 15.sp
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "VELOX",
                    color = pal.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    letterSpacing = 1.sp
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "v${BuildConfig.VERSION_NAME}",
                    color = pal.badgeFg,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(pal.badgeBg)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(pal.accentBg)
                    .clickable {
                        val clip = clipboard.getText()?.text.orEmpty()
                        val url = YouTubeEngine.extractFirstUrl(clip) ?: clip.trim()
                        if (url.isNotBlank()) {
                            viewModel.updateSearchQuery(url)
                            viewModel.submitSearch(url)
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.ContentPaste,
                    contentDescription = null,
                    tint = pal.accentFg,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = strings.pasteLinkBtn,
                    color = pal.accentFg,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
            }
        }

        // Search / URL / Playlist Omnibar
        OutlinedTextField(
            value = query,
            onValueChange = { viewModel.updateSearchQuery(it) },
            placeholder = {
                Text(
                    text = strings.searchHint,
                    color = pal.textMuted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            singleLine = true,
            leadingIcon = {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = pal.textMuted)
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                        Icon(Icons.Rounded.Close, contentDescription = null, tint = pal.textMuted)
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                keyboard?.hide()
                viewModel.submitSearch()
            }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = pal.bgInput,
                unfocusedContainerColor = pal.bgInput,
                focusedBorderColor = pal.accentBg,
                unfocusedBorderColor = pal.border,
                focusedTextColor = pal.textPrimary,
                unfocusedTextColor = pal.textPrimary,
                cursorColor = pal.accentBg
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        )

        when {
            isSearching -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = pal.accentBg)
                }
            }
            error.isNotBlank() && results.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(error, color = pal.danger, textAlign = TextAlign.Center)
                }
            }
            results.isNotEmpty() -> {
                // Active Search Results + 1-Tap Play All / Download All
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        BatchActionBar(
                            countText = "${results.size} tracks",
                            strings = strings,
                            onPlayAll = { viewModel.playSearchItem(results.first(), results) },
                            onDownloadAll = { viewModel.downloadBatchAudio(results, query) }
                        )
                    }
                    items(results, key = { it.videoId }) { item ->
                        SearchTrackRow(
                            item = item,
                            isOffline = downloadedIds.contains(item.videoId),
                            onPlay = { viewModel.playSearchItem(item, results) },
                            onAddQueue = { viewModel.addToQueueSearchItem(item) },
                            onQuickAudio = { viewModel.quickDownloadAudio(item) },
                            onInspect = { viewModel.inspectUrl(item.videoId) }
                        )
                    }
                }
            }
            else -> {
                // Discover Home Feed (Recently Played + Recent Searches + Moods + Recommended Songs!)
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 1. Recent Search History Chips
                    if (recentSearches.isNotEmpty()) {
                        item {
                            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                                Text(
                                    text = strings.recentSearches,
                                    color = pal.textMuted,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp
                                )
                                Spacer(Modifier.height(6.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(recentSearches) { pastQ ->
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(pal.bgSurface)
                                                .border(1.dp, pal.border, RoundedCornerShape(8.dp))
                                                .clickable {
                                                    viewModel.updateSearchQuery(pastQ)
                                                    viewModel.submitSearch(pastQ)
                                                }
                                                .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(pastQ, color = pal.textSecondary, fontSize = 12.sp)
                                            Spacer(Modifier.width(4.dp))
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = null,
                                                tint = pal.textMuted,
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .clickable { viewModel.libraryStore.removeSearchQuery(pastQ) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 2. Recently Played Horizontal Album-Art Shelf
                    if (recentlyPlayed.isNotEmpty()) {
                        item {
                            Column {
                                Text(
                                    text = strings.recentlyPlayed,
                                    color = pal.textMuted,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                )
                                Spacer(Modifier.height(8.dp))
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    items(recentlyPlayed.take(12), key = { it.videoId }) { recent ->
                                        RecentTrackCard(
                                            track = recent,
                                            onClick = { viewModel.playLibraryTrack(recent, recentlyPlayed) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 3. Mood / Genre Discovery Chips (Zero URL entry needed!)
                    item {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(VeloxViewModel.MOOD_PRESETS, key = { it.id }) { preset ->
                                val active = selectedMoodId == preset.id
                                val label = if (isEnglish) preset.labelEn else preset.labelTr
                                Text(
                                    text = label,
                                    color = if (active) pal.accentFg else pal.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (active) pal.accentBg else pal.bgSurface)
                                        .border(
                                            1.dp,
                                            if (active) pal.accentBg else pal.border,
                                            RoundedCornerShape(8.dp)
                                        )
                                        .clickable { viewModel.selectMood(preset.id) }
                                        .padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    // 4. Recommended Songs Header + Play All / Download All / Refresh
                    item {
                        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    val preset = VeloxViewModel.MOOD_PRESETS.firstOrNull { it.id == selectedMoodId }
                                    val title = if (selectedMoodId == "for_you") {
                                        strings.recommendedForYou
                                    } else {
                                        if (isEnglish) preset?.labelEn.orEmpty() else preset?.labelTr.orEmpty()
                                    }
                                    Text(
                                        text = title,
                                        color = pal.textPrimary,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (selectedMoodId == "for_you" && discoverSubtitle.isNotBlank()) {
                                        Text(
                                            text = "${strings.basedOnTrack}: $discoverSubtitle",
                                            color = pal.textMuted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                IconButton(onClick = { viewModel.refreshDiscover() }) {
                                    Icon(Icons.Rounded.Refresh, null, tint = pal.textSecondary, modifier = Modifier.size(20.dp))
                                }
                            }
                            if (discoverTracks.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                BatchActionBar(
                                    countText = "${discoverTracks.size}",
                                    strings = strings,
                                    onPlayAll = { viewModel.playSearchItem(discoverTracks.first(), discoverTracks) },
                                    onDownloadAll = { viewModel.downloadBatchAudio(discoverTracks, strings.recommendedForYou) }
                                )
                            }
                        }
                    }

                    if (isLoadingDiscover) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(180.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = pal.accentBg)
                            }
                        }
                    } else {
                        items(discoverTracks, key = { it.videoId }) { item ->
                            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                                SearchTrackRow(
                                    item = item,
                                    isOffline = downloadedIds.contains(item.videoId),
                                    onPlay = { viewModel.playSearchItem(item, discoverTracks) },
                                    onAddQueue = { viewModel.addToQueueSearchItem(item) },
                                    onQuickAudio = { viewModel.quickDownloadAudio(item) },
                                    onInspect = { viewModel.inspectUrl(item.videoId) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BatchActionBar(
    countText: String,
    strings: UiStrings,
    onPlayAll: () -> Unit,
    onDownloadAll: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(9.dp))
                .background(pal.accentBg)
                .clickable { onPlayAll() }
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.PlayArrow, null, tint = pal.accentFg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(5.dp))
            Text(strings.playAll, color = pal.accentFg, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(9.dp))
                .background(pal.bgSurface)
                .border(1.dp, pal.border, RoundedCornerShape(9.dp))
                .clickable { onDownloadAll() }
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Download, null, tint = pal.textPrimary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(5.dp))
            Text("${strings.downloadAll} ($countText)", color = pal.textPrimary, fontWeight = FontWeight.Medium, fontSize = 12.sp)
        }
    }
}

@Composable
private fun RecentTrackCard(
    track: LibraryTrack,
    onClick: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    Column(
        modifier = Modifier
            .width(106.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(pal.bgSurface)
            .border(1.dp, pal.border, RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(6.dp)
    ) {
        val coverModel: Any = track.localCoverPath.takeIf { it.isNotBlank() && File(it).exists() }
            ?.let { File(it) } ?: track.thumbnailUrl
        AsyncImage(
            model = coverModel,
            contentDescription = track.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(94.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(pal.bgInput)
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = track.title,
            color = pal.textPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = track.artist,
            color = pal.textMuted,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun SearchTrackRow(
    item: SearchItem,
    isOffline: Boolean,
    onPlay: () -> Unit,
    onAddQueue: () -> Unit,
    onQuickAudio: () -> Unit,
    onInspect: () -> Unit
) {
    val pal = LocalVeloxPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(pal.bgSurface)
            .border(1.dp, pal.border, RoundedCornerShape(12.dp))
            .clickable { onPlay() }
            .padding(9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            AsyncImage(
                model = item.thumbnailUrl,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 62.dp, height = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(pal.bgInput)
            )
            if (item.durationText.isNotBlank()) {
                Text(
                    text = item.durationText,
                    color = Color.White,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(3.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0xCC09090B))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                color = pal.textPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (item.viewCountText.isNotBlank()) "${item.artist} · ${item.viewCountText}" else item.artist,
                color = pal.textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onAddQueue, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = Icons.Rounded.QueueMusic,
                contentDescription = null,
                tint = pal.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }
        IconButton(onClick = onQuickAudio, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = if (isOffline) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                contentDescription = null,
                tint = if (isOffline) pal.accentBg else pal.textSecondary,
                modifier = Modifier.size(19.dp)
            )
        }
        IconButton(onClick = onInspect, modifier = Modifier.size(30.dp)) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = null,
                tint = pal.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
