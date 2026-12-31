package com.velox.studio.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velox.studio.core.YouTubeEngine

/**
 * Dedicated Music Search screen with:
 * - Instant live YouTube autocomplete suggestions while typing (~50ms)
 * - Recent searches chips
 * - 2-column Studio Genre Browse Grid when idle (zero URL needed!)
 * - Discreet Paste URL / Playlist shortcut
 */
@Composable
fun SearchScreen(
    viewModel: VeloxViewModel,
    strings: UiStrings,
    onWatchVideo: (com.velox.studio.data.SearchItem) -> Unit = {}
) {
    val pal = LocalVeloxPalette.current
    val settings by viewModel.libraryStore.settings.collectAsState()
    val playback by viewModel.playerController.state.collectAsState()
    val query by viewModel.searchQuery.collectAsState()
    val suggestions by viewModel.searchSuggestions.collectAsState()
    val results by viewModel.searchResults.collectAsState()
    val isSearching by viewModel.isSearching.collectAsState()
    val error by viewModel.searchError.collectAsState()
    val tracks by viewModel.libraryStore.tracks.collectAsState()
    val recentSearches by viewModel.libraryStore.recentSearches.collectAsState()
    var resultFilter by remember(results) { mutableIntStateOf(0) } // 0=All, 1=Songs, 2=Videos
    val activeVideoId = playback.currentTrack?.videoId.orEmpty()

    val downloadedIds = remember(tracks) {
        tracks.filter { !it.isVideo && it.isDownloaded }.map { it.videoId }.toSet()
    }
    val clipboard = LocalClipboardManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val view = LocalView.current
    val isEnglish = settings.language == "en"

    val voiceSearchLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotBlank()) {
                VeloxHaptics.confirm(view)
                keyboard?.hide()
                viewModel.updateSearchQuery(spoken)
                viewModel.submitSearch(spoken)
            }
        }
    }

    fun launchVoiceSearch() {
        VeloxHaptics.tick(view)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (isEnglish) "en-US" else "tr-TR")
            putExtra(RecognizerIntent.EXTRA_PROMPT, strings.voiceSearchPrompt)
        }
        try {
            voiceSearchLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            viewModel.notifyUser(strings.voiceSearchUnavailable)
        } catch (_: Throwable) {
            viewModel.notifyUser(strings.voiceSearchUnavailable)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bgCanvas)
    ) {
        // Header + Discreet Link/Playlist Paste Action
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = strings.navSearch,
                color = pal.textPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(pal.bgSurfaceElevated)
                    .clickable {
                        val clip = clipboard.getText()?.text.orEmpty()
                        val url = YouTubeEngine.extractFirstUrl(clip) ?: clip.trim()
                        if (url.isNotBlank()) {
                            viewModel.updateSearchQuery(url)
                            viewModel.submitSearch(url)
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.ContentPaste, null, tint = pal.accentBg, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text(strings.pasteLinkBtn, color = pal.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }

        // Focused Search Input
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
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = pal.textMuted) },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                            Icon(Icons.Rounded.Close, null, tint = pal.textMuted, modifier = Modifier.size(19.dp))
                        }
                    }
                    IconButton(onClick = { launchVoiceSearch() }) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = strings.voiceSearchPrompt,
                            tint = pal.accentBg,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                keyboard?.hide()
                viewModel.submitSearch()
            }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = pal.bgSurface,
                unfocusedContainerColor = pal.bgSurface,
                focusedBorderColor = pal.accentBg,
                unfocusedBorderColor = Color.Transparent,
                focusedTextColor = pal.textPrimary,
                unfocusedTextColor = pal.textPrimary,
                cursorColor = pal.accentBg
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 8.dp)
        )

        when {
            isSearching -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = pal.accentBg, strokeWidth = 2.5.dp)
                }
            }
            suggestions.isNotEmpty() && results.isEmpty() -> {
                // Live YouTube Autocomplete Suggestions (1-tap search!)
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 96.dp)
                ) {
                    items(suggestions) { suggestion ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    keyboard?.hide()
                                    viewModel.updateSearchQuery(suggestion)
                                    viewModel.submitSearch(suggestion)
                                }
                                .padding(horizontal = 20.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Search, null, tint = pal.textMuted, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(14.dp))
                            Text(
                                text = suggestion,
                                color = pal.textPrimary,
                                fontSize = 14.sp,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(Icons.Rounded.NorthWest, null, tint = pal.textMuted, modifier = Modifier.size(16.dp))
                        }
                        HorizontalDivider(
                            color = pal.border.copy(alpha = 0.4f),
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(horizontal = 20.dp)
                        )
                    }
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
                val musicResults = remember(results) {
                    results.filter { YouTubeEngine.isLikelyMusicTrack(it.title, it.artist, it.durationSeconds) }
                }
                val videoResults = remember(results) {
                    results.filter { !YouTubeEngine.isLikelyMusicTrack(it.title, it.artist, it.durationSeconds) }
                }
                val visibleResults = when (resultFilter) {
                    1 -> musicResults
                    2 -> videoResults
                    else -> results
                }

                // Search Results + All/Songs/Videos Filter Pills + Music-Safe Play All & Download All
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 96.dp)
                ) {
                    item {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val filterTabs = listOf(
                                Triple(0, if (isEnglish) "All" else "Tümü", results.size),
                                Triple(1, if (isEnglish) "Songs" else "Şarkılar", musicResults.size),
                                Triple(2, if (isEnglish) "Videos" else "Videolar", videoResults.size)
                            )
                            items(filterTabs) { (idx, label, count) ->
                                val active = resultFilter == idx
                                Text(
                                    text = "$label ($count)",
                                    color = if (active) pal.accentFg else pal.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(if (active) pal.accentBg else pal.bgSurfaceElevated)
                                        .clickable {
                                            VeloxHaptics.tick(view)
                                            resultFilter = idx
                                        }
                                        .padding(horizontal = 13.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                    if (resultFilter != 2 && musicResults.isNotEmpty()) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(pal.accentBg)
                                        .clickable { viewModel.playSearchItem(musicResults.first(), musicResults) }
                                        .padding(vertical = 9.dp),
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
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(pal.bgSurface)
                                        .border(1.dp, pal.border, RoundedCornerShape(10.dp))
                                        .clickable { viewModel.downloadBatchAudio(musicResults, query) }
                                        .padding(vertical = 9.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.Download, null, tint = pal.textPrimary, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("${strings.downloadAll} (${musicResults.size})", color = pal.textPrimary, fontWeight = FontWeight.Medium, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    items(visibleResults, key = { it.videoId }) { item ->
                        val isVideoItem = remember(item.videoId, item.title, item.artist, item.durationSeconds) {
                            !YouTubeEngine.isLikelyMusicTrack(item.title, item.artist, item.durationSeconds)
                        }
                        EditorialTrackRow(
                            item = item,
                            isOffline = downloadedIds.contains(item.videoId),
                            isPlayingNow = !isVideoItem && activeVideoId == item.videoId,
                            isAudioActive = playback.isPlaying,
                            showVideoBadge = isVideoItem,
                            onPlay = {
                                if (isVideoItem) {
                                    onWatchVideo(item)
                                } else {
                                    val queue = musicResults.ifEmpty { listOf(item) }
                                    viewModel.playSearchItem(item, queue)
                                }
                            },
                            onAddQueue = { viewModel.addToQueueSearchItem(item) },
                            onQuickAudio = { viewModel.quickDownloadAudio(item) },
                            onInspect = { viewModel.inspectUrl(item.videoId) }
                        )
                        HorizontalDivider(
                            color = pal.border.copy(alpha = 0.45f),
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(start = 82.dp, end = 18.dp)
                        )
                    }
                }
            }
            else -> {
                // Idle Search Screen: Recent Searches + 2-Column Editorial Genre Cards
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (recentSearches.isNotEmpty()) {
                        item {
                            Column {
                                Text(
                                    text = if (isEnglish) "Recent Searches" else "Son Aramalar",
                                    color = pal.textPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.height(10.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(recentSearches) { pastQ ->
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(18.dp))
                                                .background(pal.bgSurfaceElevated)
                                                .clickable {
                                                    viewModel.updateSearchQuery(pastQ)
                                                    viewModel.submitSearch(pastQ)
                                                }
                                                .padding(start = 13.dp, end = 9.dp, top = 7.dp, bottom = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(pastQ, color = pal.textPrimary, fontSize = 12.sp)
                                            Spacer(Modifier.width(6.dp))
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

                    item {
                        Text(
                            text = if (isEnglish) "Browse Genres" else "Türlere Göz At",
                            color = pal.textPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    val genrePalettes = listOf(
                        Color(0xFF7F1D1D) to Color(0xFF280B0E), // Crimson Noir
                        Color(0xFF312E81) to Color(0xFF12122B), // Midnight Indigo
                        Color(0xFF115E59) to Color(0xFF0A2422), // Deep Teal
                        Color(0xFF92400E) to Color(0xFF2B1508), // Warm Amber
                        Color(0xFF581C87) to Color(0xFF1D0D2B), // Noir Violet
                        Color(0xFF1E3A8A) to Color(0xFF0D1733), // Studio Cobalt
                        Color(0xFF166534) to Color(0xFF0A2615), // Pine Forest
                        Color(0xFF831843) to Color(0xFF290B18)  // Velvet Rose
                    )

                    val genres = VeloxViewModel.MOOD_PRESETS.drop(1) // exclude "for_you"
                    val rows = genres.chunked(2)
                    items(rows.indices.toList()) { rowIdx ->
                        val pair = rows[rowIdx]
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEachIndexed { colIdx, preset ->
                                val paletteIdx = (rowIdx * 2 + colIdx) % genrePalettes.size
                                val (cTop, cBot) = genrePalettes[paletteIdx]
                                val label = if (isEnglish) preset.labelEn else preset.labelTr
                                val q = if (isEnglish) preset.queryEn else preset.queryTr
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(84.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(
                                            Brush.linearGradient(colors = listOf(cTop, cBot))
                                        )
                                        .clickable {
                                            VeloxHaptics.tick(view)
                                            keyboard?.hide()
                                            viewModel.updateSearchQuery(label)
                                            viewModel.submitSearch(q)
                                        }
                                        .padding(14.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(54.dp)
                                            .align(Alignment.TopEnd)
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = 0.08f))
                                    )
                                    Text(
                                        text = label,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        letterSpacing = (-0.2).sp,
                                        modifier = Modifier.align(Alignment.BottomStart)
                                    )
                                }
                            }
                            if (pair.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}
