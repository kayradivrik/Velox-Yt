#include "core/music_library.hpp"

#include "core/config.hpp"
#include "core/music_services.hpp"

#include <nlohmann/json.hpp>

#include <algorithm>
#include <chrono>
#include <fstream>
#include <random>
#include <sstream>

namespace media::core {

namespace {

std::int64_t now_epoch_ms() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(system_clock::now().time_since_epoch()).count();
}

nlohmann::json track_to_json(const LibraryTrack& t) {
    return {
        {"id", t.id},
        {"video_id", t.video_id},
        {"title", t.title},
        {"artist", t.artist},
        {"duration_seconds", t.duration_seconds},
        {"thumbnail_url", t.thumbnail_url},
        {"local_media_path", t.local_media_path},
        {"is_video", t.is_video},
        {"quality_label", t.quality_label},
        {"file_size_bytes", t.file_size_bytes},
        {"added_at_ms", t.added_at_ms}
    };
}

LibraryTrack track_from_json(const nlohmann::json& j) {
    LibraryTrack t;
    t.id = j.value("id", std::string{});
    t.video_id = j.value("video_id", std::string{});
    t.title = j.value("title", std::string{});
    t.artist = j.value("artist", std::string{});
    t.duration_seconds = j.value("duration_seconds", static_cast<std::uint64_t>(0));
    t.thumbnail_url = j.value("thumbnail_url", std::string{});
    t.local_media_path = j.value("local_media_path", std::string{});
    t.is_video = j.value("is_video", false);
    t.quality_label = j.value("quality_label", std::string("M4A"));
    t.file_size_bytes = j.value("file_size_bytes", static_cast<std::uint64_t>(0));
    t.added_at_ms = j.value("added_at_ms", static_cast<std::int64_t>(0));
    return t;
}

bool write_atomic_file(const std::filesystem::path& target, const std::string& content) {
    std::error_code ec;
    if (target.has_parent_path()) std::filesystem::create_directories(target.parent_path(), ec);
    auto tmp = target;
    tmp += ".tmp";
    auto bak = target;
    bak += ".bak";
    {
        std::ofstream ofs(tmp, std::ios::binary | std::ios::trunc);
        if (!ofs) return false;
        ofs.write(content.data(), static_cast<std::streamsize>(content.size()));
        ofs.flush();
        if (!ofs.good()) return false;
    }
    if (std::filesystem::exists(target, ec)) {
        std::filesystem::copy_file(target, bak, std::filesystem::copy_options::overwrite_existing, ec);
    }
    std::filesystem::rename(tmp, target, ec);
    if (ec) {
        std::filesystem::copy_file(tmp, target, std::filesystem::copy_options::overwrite_existing, ec);
        std::filesystem::remove(tmp, ec);
    }
    return !ec;
}

} // namespace

std::filesystem::path MusicLibrary::default_library_path() {
    auto cfg = VeloxConfig::default_config_path();
    return cfg.parent_path() / "velox_library.json";
}

MusicLibrary::MusicLibrary(std::filesystem::path storage_path)
    : path_(storage_path.empty() ? default_library_path() : std::move(storage_path)) {
    std::lock_guard lock(mutex_);
    load_locked();
}

std::string MusicLibrary::make_uid() {
    static thread_local std::mt19937_64 rng{std::random_device{}()};
    std::ostringstream oss;
    oss << std::hex << rng();
    return oss.str();
}

void MusicLibrary::load_locked() {
    auto try_read = [&](const std::filesystem::path& p) -> bool {
        std::ifstream ifs(p, std::ios::binary);
        if (!ifs) return false;
        nlohmann::json root = nlohmann::json::parse(ifs, nullptr, false);
        if (root.is_discarded() || !root.is_object()) return false;

        tracks_.clear();
        if (root.contains("tracks") && root["tracks"].is_array()) {
            for (const auto& el : root["tracks"]) {
                if (el.is_object()) tracks_.push_back(track_from_json(el));
            }
        }
        liked_ids_.clear();
        if (root.contains("liked_ids") && root["liked_ids"].is_array()) {
            for (const auto& el : root["liked_ids"]) {
                if (el.is_string()) liked_ids_.insert(el.get<std::string>());
            }
        }
        playlists_.clear();
        if (root.contains("playlists") && root["playlists"].is_array()) {
            for (const auto& el : root["playlists"]) {
                if (!el.is_object()) continue;
                UserPlaylist pl;
                pl.id = el.value("id", make_uid());
                pl.name = el.value("name", std::string("Playlist"));
                if (el.contains("track_ids") && el["track_ids"].is_array()) {
                    for (const auto& tid : el["track_ids"]) {
                        if (tid.is_string()) pl.track_ids.push_back(tid.get<std::string>());
                    }
                }
                playlists_.push_back(std::move(pl));
            }
        }
        recently_played_.clear();
        if (root.contains("recently_played") && root["recently_played"].is_array()) {
            for (const auto& el : root["recently_played"]) {
                if (el.is_object()) recently_played_.push_back(track_from_json(el));
            }
        }
        if (root.contains("stats") && root["stats"].is_object()) {
            const auto& st = root["stats"];
            stats_.total_plays = st.value("total_plays", static_cast<std::uint64_t>(0));
            stats_.total_listened_seconds = st.value("total_listened_seconds", static_cast<std::uint64_t>(0));
            if (st.contains("artist_plays") && st["artist_plays"].is_object()) {
                for (const auto& [k, v] : st["artist_plays"].items()) {
                    if (v.is_number_unsigned() || v.is_number_integer()) {
                        stats_.artist_plays[k] = static_cast<std::uint64_t>(std::max<std::int64_t>(0, v.get<std::int64_t>()));
                    }
                }
            }
            if (st.contains("artist_seconds") && st["artist_seconds"].is_object()) {
                for (const auto& [k, v] : st["artist_seconds"].items()) {
                    if (v.is_number_unsigned() || v.is_number_integer()) {
                        stats_.artist_seconds[k] = static_cast<std::uint64_t>(std::max<std::int64_t>(0, v.get<std::int64_t>()));
                    }
                }
            }
            if (st.contains("track_stats") && st["track_stats"].is_object()) {
                for (const auto& [k, v] : st["track_stats"].items()) {
                    if (!v.is_object()) continue;
                    TrackStatEntry e;
                    e.video_id = k;
                    e.title = v.value("title", std::string{});
                    e.artist = v.value("artist", std::string{});
                    e.play_count = v.value("play_count", static_cast<std::uint64_t>(0));
                    e.listened_seconds = v.value("listened_seconds", static_cast<std::uint64_t>(0));
                    stats_.track_stats[k] = std::move(e);
                }
            }
        }
        if (root.contains("profile") && root["profile"].is_object()) {
            profile_.name = root["profile"].value("name", std::string{});
            profile_.bio = root["profile"].value("bio", std::string{});
            profile_.avatar_path = root["profile"].value("avatar_path", std::string{});
        }
        return true;
    };

    if (!try_read(path_)) {
        auto bak = path_;
        bak += ".bak";
        try_read(bak);
    }
}

void MusicLibrary::save_locked() const {
    nlohmann::json root;
    root["schema_version"] = 1;
    root["tracks"] = nlohmann::json::array();
    for (const auto& t : tracks_) root["tracks"].push_back(track_to_json(t));

    root["liked_ids"] = nlohmann::json::array();
    for (const auto& id : liked_ids_) root["liked_ids"].push_back(id);

    root["playlists"] = nlohmann::json::array();
    for (const auto& pl : playlists_) {
        root["playlists"].push_back({{"id", pl.id}, {"name", pl.name}, {"track_ids", pl.track_ids}});
    }

    root["recently_played"] = nlohmann::json::array();
    for (const auto& r : recently_played_) root["recently_played"].push_back(track_to_json(r));

    nlohmann::json ts = nlohmann::json::object();
    for (const auto& [vid, e] : stats_.track_stats) {
        ts[vid] = {{"title", e.title}, {"artist", e.artist},
                   {"play_count", e.play_count}, {"listened_seconds", e.listened_seconds}};
    }
    root["stats"] = {
        {"total_plays", stats_.total_plays},
        {"total_listened_seconds", stats_.total_listened_seconds},
        {"artist_plays", stats_.artist_plays},
        {"artist_seconds", stats_.artist_seconds},
        {"track_stats", ts}
    };
    root["profile"] = {
        {"name", profile_.name},
        {"bio", profile_.bio},
        {"avatar_path", profile_.avatar_path}
    };

    write_atomic_file(path_, root.dump(2, ' ', false, nlohmann::json::error_handler_t::replace));
}

void MusicLibrary::upsert_track(const LibraryTrack& track) {
    std::lock_guard lock(mutex_);
    LibraryTrack copy = track;
    if (copy.id.empty()) copy.id = make_uid();
    if (copy.added_at_ms == 0) copy.added_at_ms = now_epoch_ms();
    // Preserve existing track ID when updating same video_id so playlists never orphan!
    if (!copy.video_id.empty()) {
        for (const auto& t : tracks_) {
            if (t.video_id == copy.video_id && t.is_video == copy.is_video && !t.id.empty()) {
                copy.id = t.id;
                break;
            }
        }
    }
    tracks_.erase(std::remove_if(tracks_.begin(), tracks_.end(), [&](const LibraryTrack& t) {
        return (!copy.video_id.empty() && t.video_id == copy.video_id && t.is_video == copy.is_video) ||
               t.id == copy.id;
    }), tracks_.end());
    tracks_.insert(tracks_.begin(), std::move(copy));
    save_locked();
}

std::optional<DetachedTrack> MusicLibrary::detach_for_undo(std::string_view track_id) {
    std::lock_guard lock(mutex_);
    for (std::size_t i = 0; i < tracks_.size(); ++i) {
        if (tracks_[i].id == track_id) {
            DetachedTrack rec;
            rec.track = tracks_[i];
            rec.original_index = i;
            for (auto& pl : playlists_) {
                auto it = std::find(pl.track_ids.begin(), pl.track_ids.end(), track_id);
                if (it != pl.track_ids.end()) {
                    rec.playlist_ids.push_back(pl.id);
                    pl.track_ids.erase(std::remove(pl.track_ids.begin(), pl.track_ids.end(), track_id), pl.track_ids.end());
                }
            }
            tracks_.erase(tracks_.begin() + static_cast<std::ptrdiff_t>(i));
            save_locked();
            return rec;
        }
    }
    return std::nullopt;
}

void MusicLibrary::restore_detached(const DetachedTrack& rec) {
    std::lock_guard lock(mutex_);
    bool exists = std::any_of(tracks_.begin(), tracks_.end(), [&](const LibraryTrack& t) {
        return t.id == rec.track.id;
    });
    if (!exists) {
        std::size_t idx = std::min(rec.original_index, tracks_.size());
        tracks_.insert(tracks_.begin() + static_cast<std::ptrdiff_t>(idx), rec.track);
    }
    for (const auto& pid : rec.playlist_ids) {
        for (auto& pl : playlists_) {
            if (pl.id == pid && std::find(pl.track_ids.begin(), pl.track_ids.end(), rec.track.id) == pl.track_ids.end()) {
                pl.track_ids.push_back(rec.track.id);
            }
        }
    }
    save_locked();
}

void MusicLibrary::finalize_delete_file(const LibraryTrack& track) const {
    if (track.local_media_path.empty()) return;
    std::error_code ec;
    std::filesystem::remove(utf8_to_path(track.local_media_path), ec);
}

bool MusicLibrary::toggle_like(std::string_view video_id) {
    std::lock_guard lock(mutex_);
    std::string key(video_id);
    bool liked = false;
    if (liked_ids_.count(key)) liked_ids_.erase(key);
    else {
        liked_ids_.insert(key);
        liked = true;
    }
    save_locked();
    return liked;
}

bool MusicLibrary::is_liked(std::string_view video_id) const {
    std::lock_guard lock(mutex_);
    return liked_ids_.count(std::string(video_id)) > 0;
}

UserPlaylist MusicLibrary::create_playlist(std::string_view name) {
    std::lock_guard lock(mutex_);
    UserPlaylist pl;
    pl.id = make_uid();
    pl.name = name.empty() ? "Playlist" : std::string(name);
    playlists_.insert(playlists_.begin(), pl);
    save_locked();
    return pl;
}

bool MusicLibrary::rename_playlist(std::string_view playlist_id, std::string_view new_name) {
    if (new_name.empty()) return false;
    std::lock_guard lock(mutex_);
    for (auto& pl : playlists_) {
        if (pl.id == playlist_id) {
            pl.name = std::string(new_name);
            save_locked();
            return true;
        }
    }
    return false;
}

void MusicLibrary::delete_playlist(std::string_view playlist_id) {
    std::lock_guard lock(mutex_);
    playlists_.erase(std::remove_if(playlists_.begin(), playlists_.end(), [&](const UserPlaylist& p) {
        return p.id == playlist_id;
    }), playlists_.end());
    save_locked();
}

void MusicLibrary::add_track_to_playlist(std::string_view playlist_id, std::string_view track_id) {
    std::lock_guard lock(mutex_);
    for (auto& pl : playlists_) {
        if (pl.id == playlist_id) {
            if (std::find(pl.track_ids.begin(), pl.track_ids.end(), track_id) == pl.track_ids.end()) {
                pl.track_ids.emplace_back(track_id);
                save_locked();
            }
            break;
        }
    }
}

void MusicLibrary::remove_track_from_playlist(std::string_view playlist_id, std::string_view track_id) {
    std::lock_guard lock(mutex_);
    for (auto& pl : playlists_) {
        if (pl.id == playlist_id) {
            pl.track_ids.erase(std::remove(pl.track_ids.begin(), pl.track_ids.end(), track_id), pl.track_ids.end());
            save_locked();
            break;
        }
    }
}

void MusicLibrary::record_recently_played(const LibraryTrack& track) {
    if (track.is_video || !is_likely_music_track(track.title, track.artist, track.duration_seconds)) return;
    std::lock_guard lock(mutex_);
    recently_played_.erase(std::remove_if(recently_played_.begin(), recently_played_.end(), [&](const LibraryTrack& t) {
        return t.video_id == track.video_id;
    }), recently_played_.end());
    recently_played_.insert(recently_played_.begin(), track);
    if (recently_played_.size() > 20) recently_played_.resize(20);
    save_locked();
}

void MusicLibrary::record_play_start(const LibraryTrack& track) {
    if (track.video_id.empty()) return;
    std::lock_guard lock(mutex_);
    auto [ct, ca] = clean_display_metadata(track.title, track.artist);
    stats_.total_plays++;
    auto& e = stats_.track_stats[track.video_id];
    e.video_id = track.video_id;
    e.title = ct;
    e.artist = ca;
    e.play_count++;
    stats_.artist_plays[ca]++;
    save_locked();
}

void MusicLibrary::add_listened_seconds(const LibraryTrack& track, std::uint64_t delta_sec) {
    if (delta_sec == 0 || track.video_id.empty()) return;
    std::lock_guard lock(mutex_);
    auto [ct, ca] = clean_display_metadata(track.title, track.artist);
    stats_.total_listened_seconds += delta_sec;
    auto& e = stats_.track_stats[track.video_id];
    e.video_id = track.video_id;
    if (e.title.empty()) e.title = ct;
    if (e.artist.empty()) e.artist = ca;
    e.listened_seconds += delta_sec;
    stats_.artist_seconds[ca] += delta_sec;
    save_locked();
}

void MusicLibrary::update_profile(std::string_view name, std::string_view bio, std::string_view avatar_path) {
    auto safe_utf8_trim = [](std::string_view sv, std::size_t max_bytes) -> std::string {
        if (sv.size() <= max_bytes) return std::string(sv);
        std::size_t end = max_bytes;
        while (end > 0 && (static_cast<unsigned char>(sv[end]) & 0xC0u) == 0x80u) --end;
        return std::string(sv.substr(0, end));
    };
    std::lock_guard lock(mutex_);
    profile_.name = safe_utf8_trim(name, 48);
    profile_.bio = safe_utf8_trim(bio, 128);
    profile_.avatar_path = std::string(avatar_path);
    save_locked();
}

std::optional<LibraryTrack> MusicLibrary::find_offline_audio(std::string_view video_id) const {
    std::lock_guard lock(mutex_);
    for (const auto& t : tracks_) {
        if (!t.is_video && t.video_id == video_id && !t.local_media_path.empty()) {
            std::error_code ec;
            if (std::filesystem::exists(utf8_to_path(t.local_media_path), ec)) return t;
        }
    }
    return std::nullopt;
}

std::vector<LibraryTrack> MusicLibrary::tracks() const {
    std::lock_guard lock(mutex_);
    return tracks_;
}

std::set<std::string> MusicLibrary::liked_ids() const {
    std::lock_guard lock(mutex_);
    return liked_ids_;
}

std::vector<UserPlaylist> MusicLibrary::playlists() const {
    std::lock_guard lock(mutex_);
    return playlists_;
}

std::vector<LibraryTrack> MusicLibrary::recently_played() const {
    std::lock_guard lock(mutex_);
    return recently_played_;
}

ListeningStats MusicLibrary::stats() const {
    std::lock_guard lock(mutex_);
    return stats_;
}

LocalProfile MusicLibrary::profile() const {
    std::lock_guard lock(mutex_);
    return profile_;
}

std::string MusicLibrary::export_backup_json() const {
    std::lock_guard lock(mutex_);
    nlohmann::json root;
    root["schema_version"] = 1;
    root["liked_ids"] = nlohmann::json::array();
    for (const auto& id : liked_ids_) root["liked_ids"].push_back(id);
    root["playlists"] = nlohmann::json::array();
    for (const auto& pl : playlists_) {
        root["playlists"].push_back({{"id", pl.id}, {"name", pl.name}, {"track_ids", pl.track_ids}});
    }
    root["tracks"] = nlohmann::json::array();
    for (const auto& t : tracks_) root["tracks"].push_back(track_to_json(t));
    return root.dump(2);
}

Result<std::size_t> MusicLibrary::import_backup_json(std::string_view raw_json,
                                                     bool allow_local_paths) {
    if (raw_json.size() > 10ULL * 1024ULL * 1024ULL) {
        return make_error(ErrorCode::InvalidArgument, "Backup file too large (> 10 MB)");
    }
    nlohmann::json root = nlohmann::json::parse(raw_json, nullptr, false);
    if (root.is_discarded() || !root.is_object()) {
        return make_error(ErrorCode::ParseError, "Invalid VELOX backup JSON");
    }

    std::lock_guard lock(mutex_);
    // Automatic pre-import safety backup
    auto safety = path_.parent_path() / "velox_pre_import_safety.json";
    save_locked();
    std::error_code ec;
    if (std::filesystem::exists(path_, ec)) {
        std::filesystem::copy_file(path_, safety, std::filesystem::copy_options::overwrite_existing, ec);
    }

    std::size_t added = 0;
    if (root.contains("tracks") && root["tracks"].is_array()) {
        for (const auto& el : root["tracks"]) {
            if (!el.is_object()) continue;
            LibraryTrack t = track_from_json(el);
            if (!allow_local_paths) {
                // Security: never allow untrusted remote sync payloads to inject arbitrary PC file paths!
                t.local_media_path.clear();
            }
            if (t.video_id.empty()) continue;
            const bool exists = std::any_of(tracks_.begin(), tracks_.end(), [&](const LibraryTrack& ex) {
                return ex.id == t.id || (!t.video_id.empty() && ex.video_id == t.video_id);
            });
            if (!exists) {
                if (t.id.empty()) t.id = make_uid();
                tracks_.push_back(std::move(t));
                added++;
            }
        }
    }
    if (root.contains("liked_ids") && root["liked_ids"].is_array()) {
        for (const auto& id : root["liked_ids"]) {
            if (id.is_string() && liked_ids_.insert(id.get<std::string>()).second) added++;
        }
    }
    if (root.contains("playlists") && root["playlists"].is_array()) {
        for (const auto& el : root["playlists"]) {
            if (!el.is_object()) continue;
            std::string name = el.value("name", std::string{});
            if (name.empty()) continue;
            bool exists = std::any_of(playlists_.begin(), playlists_.end(), [&](const UserPlaylist& p) {
                return p.name == name;
            });
            if (!exists) {
                UserPlaylist pl;
                pl.id = el.value("id", make_uid());
                pl.name = name;
                if (el.contains("track_ids") && el["track_ids"].is_array()) {
                    for (const auto& tid : el["track_ids"]) {
                        if (tid.is_string()) pl.track_ids.push_back(tid.get<std::string>());
                    }
                }
                playlists_.push_back(std::move(pl));
                added++;
            }
        }
    }
    save_locked();
    return added;
}

} // namespace media::core
