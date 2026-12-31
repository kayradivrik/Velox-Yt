#pragma once

#include "core/result.hpp"

#include <cstdint>
#include <filesystem>
#include <map>
#include <mutex>
#include <optional>
#include <set>
#include <string>
#include <string_view>
#include <vector>

namespace media::core {

struct LibraryTrack {
    std::string id;
    std::string video_id;
    std::string title;
    std::string artist;
    std::uint64_t duration_seconds{0};
    std::string thumbnail_url;
    std::string local_media_path;
    bool is_video{false};
    std::string quality_label{"M4A"};
    std::uint64_t file_size_bytes{0};
    std::int64_t added_at_ms{0};
};

struct UserPlaylist {
    std::string id;
    std::string name;
    std::vector<std::string> track_ids;
};

struct TrackStatEntry {
    std::string video_id;
    std::string title;
    std::string artist;
    std::uint64_t play_count{0};
    std::uint64_t listened_seconds{0};
};

struct ListeningStats {
    std::uint64_t total_plays{0};
    std::uint64_t total_listened_seconds{0};
    std::map<std::string, TrackStatEntry> track_stats;
    std::map<std::string, std::uint64_t> artist_plays;
    std::map<std::string, std::uint64_t> artist_seconds;
};

struct LocalProfile {
    std::string name;
    std::string bio;
    std::string avatar_path;
};

struct DetachedTrack {
    LibraryTrack track;
    std::size_t original_index{0};
    std::vector<std::string> playlist_ids;
};

class MusicLibrary {
public:
    explicit MusicLibrary(std::filesystem::path storage_path = {});

    [[nodiscard]] static std::filesystem::path default_library_path();

    void upsert_track(const LibraryTrack& track);
    std::optional<DetachedTrack> detach_for_undo(std::string_view track_id);
    void restore_detached(const DetachedTrack& rec);
    void finalize_delete_file(const LibraryTrack& track) const;

    bool toggle_like(std::string_view video_id);
    [[nodiscard]] bool is_liked(std::string_view video_id) const;

    UserPlaylist create_playlist(std::string_view name);
    bool rename_playlist(std::string_view playlist_id, std::string_view new_name);
    void delete_playlist(std::string_view playlist_id);
    void add_track_to_playlist(std::string_view playlist_id, std::string_view track_id);
    void remove_track_from_playlist(std::string_view playlist_id, std::string_view track_id);

    void record_recently_played(const LibraryTrack& track);
    void record_play_start(const LibraryTrack& track);
    void add_listened_seconds(const LibraryTrack& track, std::uint64_t delta_sec);
    void update_profile(std::string_view name, std::string_view bio, std::string_view avatar_path);

    [[nodiscard]] std::optional<LibraryTrack> find_offline_audio(std::string_view video_id) const;
    [[nodiscard]] std::vector<LibraryTrack> tracks() const;
    [[nodiscard]] std::set<std::string> liked_ids() const;
    [[nodiscard]] std::vector<UserPlaylist> playlists() const;
    [[nodiscard]] std::vector<LibraryTrack> recently_played() const;
    [[nodiscard]] ListeningStats stats() const;
    [[nodiscard]] LocalProfile profile() const;

    [[nodiscard]] std::string export_backup_json() const;
    [[nodiscard]] Result<std::size_t> import_backup_json(std::string_view raw_json,
                                                         bool allow_local_paths = true);

private:
    std::filesystem::path path_;
    mutable std::mutex mutex_;
    std::vector<LibraryTrack> tracks_;
    std::set<std::string> liked_ids_;
    std::vector<UserPlaylist> playlists_;
    std::vector<LibraryTrack> recently_played_;
    ListeningStats stats_;
    LocalProfile profile_;

    void load_locked();
    void save_locked() const;
    static std::string make_uid();
};

} // namespace media::core
