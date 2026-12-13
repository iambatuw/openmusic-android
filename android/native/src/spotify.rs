use std::collections::HashSet;

use crate::json::{self, escape_json_str};
use crate::matching::normalize_str;

pub struct ImportedTrack {
    pub title: String,
    pub artist: String,
    pub playlist: String,
}

/// Parses Spotify YourLibrary.json or Playlist*.json documents and returns normalized JSON array.
pub fn parse_spotify_export_json(documents: &[String]) -> String {
    let mut seen: HashSet<String> = HashSet::new();
    let mut tracks: Vec<ImportedTrack> = Vec::new();
    const MAX_TRACKS: usize = 20_000;

    for raw in documents {
        let Ok(doc) = json::parse(raw) else {
            continue;
        };

        if let Some(liked) = doc.get("tracks").and_then(|v| v.as_array()) {
            for item in liked {
                let title = item.get_str("track").trim();
                let artist = item.get_str("artist").trim();
                push_unique(&mut seen, &mut tracks, title, artist, "Liked Songs", MAX_TRACKS);
            }
        }

        if let Some(playlists) = doc.get("playlists").and_then(|v| v.as_array()) {
            for pl in playlists {
                let mut pl_name = pl.get_str("name").trim();
                if pl_name.is_empty() {
                    pl_name = "Imported Playlist";
                }
                if let Some(items) = pl.get("items").and_then(|v| v.as_array()) {
                    for entry in items {
                        if let Some(song) = entry.get("track") {
                            let title = song.get_str("trackName").trim();
                            let artist = song.get_str("artistName").trim();
                            push_unique(&mut seen, &mut tracks, title, artist, pl_name, MAX_TRACKS);
                        }
                    }
                }
            }
        }
    }

    let items: Vec<String> = tracks
        .iter()
        .map(|t| {
            format!(
                "{{\"title\":{},\"artist\":{},\"playlist\":{}}}",
                escape_json_str(&t.title),
                escape_json_str(&t.artist),
                escape_json_str(&t.playlist)
            )
        })
        .collect();
    format!("[{}]", items.join(","))
}

fn push_unique(
    seen: &mut HashSet<String>,
    tracks: &mut Vec<ImportedTrack>,
    title: &str,
    artist: &str,
    playlist: &str,
    max_tracks: usize,
) {
    if title.is_empty() || artist.is_empty() || tracks.len() >= max_tracks {
        return;
    }
    let key = format!(
        "{}|{}|{}",
        normalize_str(playlist),
        normalize_str(title),
        normalize_str(artist)
    );
    if seen.insert(key) {
        tracks.push(ImportedTrack {
            title: title.to_string(),
            artist: artist.to_string(),
            playlist: playlist.to_string(),
        });
    }
}
