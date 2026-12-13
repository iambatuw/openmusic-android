use std::fs;
use std::path::Path;

use crate::json::{self, escape_json_str, JsonValue};

#[derive(Clone)]
pub struct Track {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub page_url: String,
    pub artwork_url: String,
    pub duration_sec: i32,
    pub stream_url: String,
}

#[derive(Clone)]
pub struct Playlist {
    pub name: String,
    pub tracks: Vec<Track>,
}

const MAX_HISTORY: usize = 100;

fn track_from_json(v: &JsonValue) -> Option<Track> {
    let id = v.get_str("id").to_string();
    let title = v.get_str("title").to_string();
    if id.is_empty() || title.is_empty() {
        return None;
    }
    Some(Track {
        id,
        title,
        artist: v.get_str("artist").to_string(),
        page_url: {
            let p = v.get_str("pageUrl");
            if p.is_empty() { "https://audius.co".to_string() } else { p.to_string() }
        },
        artwork_url: v.get_str("artworkUrl").to_string(),
        duration_sec: v.get("durationSec").and_then(|n| n.as_f64()).unwrap_or(0.0) as i32,
        stream_url: v.get_str("streamUrl").to_string(),
    })
}

fn track_to_json(t: &Track) -> String {
    format!(
        "{{\"id\":{},\"title\":{},\"artist\":{},\"pageUrl\":{},\"artworkUrl\":{},\"durationSec\":{},\"streamUrl\":{}}}",
        escape_json_str(&t.id),
        escape_json_str(&t.title),
        escape_json_str(&t.artist),
        escape_json_str(&t.page_url),
        escape_json_str(&t.artwork_url),
        t.duration_sec,
        escape_json_str(&t.stream_url)
    )
}

pub fn tracks_to_json_array(tracks: &[Track]) -> String {
    let items: Vec<String> = tracks.iter().map(track_to_json).collect();
    format!("[{}]", items.join(","))
}

pub fn load_track_list(dir: &str, filename: &str) -> Vec<Track> {
    let path = Path::new(dir).join(filename);
    let Ok(raw) = fs::read_to_string(path) else {
        return Vec::new();
    };
    let Ok(JsonValue::Array(arr)) = json::parse(&raw) else {
        return Vec::new();
    };
    arr.iter().filter_map(track_from_json).collect()
}

fn save_track_list(dir: &str, filename: &str, tracks: &[Track]) {
    let path = Path::new(dir).join(filename);
    let _ = fs::write(path, tracks_to_json_array(tracks));
}

pub fn is_favorite(dir: &str, track_id: &str) -> bool {
    load_track_list(dir, "favorites.json")
        .iter()
        .any(|t| t.id == track_id)
}

pub fn toggle_favorite(dir: &str, track: Track) -> bool {
    let mut list = load_track_list(dir, "favorites.json");
    if let Some(pos) = list.iter().position(|t| t.id == track.id) {
        list.remove(pos);
        save_track_list(dir, "favorites.json", &list);
        false
    } else {
        list.insert(0, track);
        save_track_list(dir, "favorites.json", &list);
        true
    }
}

pub fn record_history(dir: &str, track: Track) {
    let mut list = load_track_list(dir, "history.json");
    if let Some(pos) = list.iter().position(|t| t.id == track.id) {
        list.remove(pos);
    }
    list.insert(0, track);
    if list.len() > MAX_HISTORY {
        list.truncate(MAX_HISTORY);
    }
    save_track_list(dir, "history.json", &list);
}

pub fn load_playlists(dir: &str) -> Vec<Playlist> {
    let path = Path::new(dir).join("playlists.json");
    let Ok(raw) = fs::read_to_string(path) else {
        return Vec::new();
    };
    let Ok(JsonValue::Array(arr)) = json::parse(&raw) else {
        return Vec::new();
    };
    let mut out = Vec::new();
    for item in arr {
        let name = item.get_str("name");
        if name.is_empty() {
            continue;
        }
        let tracks = item
            .get("tracks")
            .and_then(|v| v.as_array())
            .map(|a| a.iter().filter_map(track_from_json).collect())
            .unwrap_or_default();
        out.push(Playlist {
            name: name.to_string(),
            tracks,
        });
    }
    out
}

pub fn playlists_to_json(playlists: &[Playlist]) -> String {
    let items: Vec<String> = playlists
        .iter()
        .map(|p| {
            format!(
                "{{\"name\":{},\"tracks\":{}}}",
                escape_json_str(&p.name),
                tracks_to_json_array(&p.tracks)
            )
        })
        .collect();
    format!("[{}]", items.join(","))
}

fn save_playlists(dir: &str, playlists: &[Playlist]) {
    let path = Path::new(dir).join("playlists.json");
    let _ = fs::write(path, playlists_to_json(playlists));
}

pub fn create_playlist(dir: &str, name: &str) {
    let trimmed = name.trim();
    if trimmed.is_empty() {
        return;
    }
    let mut all = load_playlists(dir);
    if all.iter().any(|p| p.name.eq_ignore_ascii_case(trimmed)) {
        return;
    }
    all.push(Playlist {
        name: trimmed.to_string(),
        tracks: Vec::new(),
    });
    save_playlists(dir, &all);
}

pub fn add_track_to_playlist(dir: &str, playlist_name: &str, track: Track) {
    let mut all = load_playlists(dir);
    for p in &mut all {
        if p.name == playlist_name {
            if !p.tracks.iter().any(|t| t.id == track.id) {
                p.tracks.push(track);
                save_playlists(dir, &all);
            }
            return;
        }
    }
}

pub fn remove_track_from_playlist(dir: &str, playlist_name: &str, track_id: &str) {
    let mut all = load_playlists(dir);
    for p in &mut all {
        if p.name == playlist_name {
            p.tracks.retain(|t| t.id != track_id);
            save_playlists(dir, &all);
            return;
        }
    }
}

pub fn delete_playlist(dir: &str, playlist_name: &str) {
    let mut all = load_playlists(dir);
    all.retain(|p| p.name != playlist_name);
    save_playlists(dir, &all);
}
