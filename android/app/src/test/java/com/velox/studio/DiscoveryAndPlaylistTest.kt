package com.velox.studio

import com.velox.studio.core.YouTubeEngine
import com.velox.studio.data.LibraryStore
import com.velox.studio.data.LibraryTrack
import com.velox.studio.data.SearchItem
import com.velox.studio.player.PlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiscoveryAndPlaylistTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun extractsPlaylistIdFromStandardAndMixUrls() {
        assertEquals(
            "PLFgquLnL59alCl_2TQvOiD5Vgm1hCaGSI",
            YouTubeEngine.extractPlaylistId("https://www.youtube.com/playlist?list=PLFgquLnL59alCl_2TQvOiD5Vgm1hCaGSI")
        )
        assertEquals(
            "RDdQw4w9WgXcQ",
            YouTubeEngine.extractPlaylistId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=RDdQw4w9WgXcQ&start_radio=1")
        )
        assertNull(YouTubeEngine.extractPlaylistId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun parsesRelatedRadioAndPlaylistRenderersCleanly() {
        val sampleNextJson = """
            {
              "contents": {
                "playlist": {
                  "title": "My Mix",
                  "contents": [
                    {
                      "playlistPanelVideoRenderer": {
                        "videoId": "seed1234567",
                        "title": { "simpleText": "Seed Song" },
                        "shortBylineText": { "runs": [ { "text": "Artist A" } ] },
                        "lengthText": { "simpleText": "3:20" }
                      }
                    },
                    {
                      "playlistPanelVideoRenderer": {
                        "videoId": "rec00000001",
                        "title": { "simpleText": "Recommended One" },
                        "shortBylineText": { "runs": [ { "text": "Artist B" } ] },
                        "lengthText": { "simpleText": "4:05" }
                      }
                    },
                    {
                      "compactVideoRenderer": {
                        "videoId": "rec00000002",
                        "title": { "runs": [ { "text": "Recommended Two" } ] },
                        "longBylineText": { "runs": [ { "text": "Artist C" } ] },
                        "lengthText": { "simpleText": "2:58" }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val related = YouTubeEngine.parseRelatedTracksFromJson(
            jsonText = sampleNextJson,
            excludeVideoId = "seed1234567"
        )
        assertEquals(2, related.size)
        assertEquals("rec00000001", related[0].videoId)
        assertEquals("Artist B", related[0].artist)
        assertEquals(245L, related[0].durationSeconds)
        assertEquals("rec00000002", related[1].videoId)

        val pl = YouTubeEngine.parsePlaylistFromJson(sampleNextJson, "RDseed1234567")
        assertEquals("My Mix", pl.title)
        // Only the 2 playlistPanelVideoRenderer items belong to the playlist (compactVideoRenderer is sidebar-only)
        assertEquals(2, pl.items.size)
        assertEquals("seed1234567", pl.items[0].videoId)
        assertEquals("rec00000001", pl.items[1].videoId)
    }

    @Test
    fun autoplayRadioPicksUnplayedRecommendationFirst() {
        val recs = listOf(
            SearchItem("vid00000001", "Song 1", "A", "3:00", 180L, ""),
            SearchItem("vid00000002", "Song 2", "B", "3:30", 210L, ""),
            SearchItem("vid00000003", "Song 3", "C", "4:00", 240L, "")
        )
        val queue = listOf(
            LibraryTrack("1", "vid00000001", "Song 1", "A", 180L, ""),
            LibraryTrack("2", "vid00000002", "Song 2", "B", 210L, "")
        )
        val next = PlayerController.pickNextAutoplayCandidate(recs, queue)
        assertEquals("vid00000003", next?.videoId)
    }

    @Test
    fun persistsRecentSearchesAndRecentlyPlayedAtomically() {
        val dir = tempFolder.newFolder("velox_history")
        val store1 = LibraryStore(dir)
        store1.recordSearchQuery("Duman")
        store1.recordSearchQuery("Ceza")
        store1.recordSearchQuery("Duman") // moves to front without duplicate

        store1.recordRecentlyPlayed(
            LibraryTrack("h1", "dQw4w9WgXcQ", "Test Track", "Artist", 200L, "")
        )

        val store2 = LibraryStore(dir)
        assertEquals(listOf("Duman", "Ceza"), store2.recentSearches.value)
        assertEquals(1, store2.recentlyPlayed.value.size)
        assertEquals("dQw4w9WgXcQ", store2.recentlyPlayed.value.first().videoId)
    }

    @Test
    fun parsesYoutubeAutocompleteAndLockupViewModelCleanly() {
        val suggestJson = """["duman",["duman kufi","duman senden daha güzel","duman kufi"]]"""
        val suggestions = YouTubeEngine.parseAutocompleteJson(suggestJson)
        assertEquals(listOf("duman kufi", "duman senden daha güzel"), suggestions)

        val lockupJson = """
            {
              "lockupViewModel": {
                "contentId": "lk000000001",
                "contentType": "LOCKUP_CONTENT_TYPE_VIDEO",
                "contentImage": {
                  "thumbnailViewModel": {
                    "overlays": [
                      { "badge": { "text": "3:42" } }
                    ]
                  }
                },
                "metadata": {
                  "lockupMetadataViewModel": {
                    "title": { "content": "Modern Lockup Track" },
                    "metadata": {
                      "contentMetadataViewModel": {
                        "metadataRows": [
                          {
                            "metadataParts": [
                              { "text": { "content": "VELOX Artist" } }
                            ]
                          }
                        ]
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val parsed = YouTubeEngine.parseRelatedTracksFromJson(lockupJson)
        assertEquals(1, parsed.size)
        assertEquals("lk000000001", parsed[0].videoId)
        assertEquals("Modern Lockup Track", parsed[0].title)
        assertEquals("VELOX Artist", parsed[0].artist)
        assertEquals(222L, parsed[0].durationSeconds)
    }
}
