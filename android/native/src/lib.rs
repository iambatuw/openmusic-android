mod json;
mod library;
mod matching;
mod spotify;

use std::ffi::{CStr, CString};
use std::os::raw::{c_char, c_int, c_void};

use library::Track;

type JniEnvPtr = *mut *const *const c_void;
type JClass = *mut c_void;
type JString = *mut c_void;
type JBoolean = u8;

const IDX_NEW_STRING_UTF: usize = 167;
const IDX_GET_STRING_UTF_CHARS: usize = 169;
const IDX_RELEASE_STRING_UTF_CHARS: usize = 170;

unsafe fn jstring_to_string(env: JniEnvPtr, jstr: JString) -> String {
    if env.is_null() || jstr.is_null() {
        return String::new();
    }
    let vtable = *env;
    let get_chars: unsafe extern "C" fn(JniEnvPtr, JString, *mut u8) -> *const c_char =
        std::mem::transmute(*vtable.add(IDX_GET_STRING_UTF_CHARS));
    let release_chars: unsafe extern "C" fn(JniEnvPtr, JString, *const c_char) =
        std::mem::transmute(*vtable.add(IDX_RELEASE_STRING_UTF_CHARS));

    let ptr = get_chars(env, jstr, std::ptr::null_mut());
    if ptr.is_null() {
        return String::new();
    }
    let text = CStr::from_ptr(ptr).to_string_lossy().into_owned();
    release_chars(env, jstr, ptr);
    text
}

unsafe fn string_to_jstring(env: JniEnvPtr, s: &str) -> JString {
    if env.is_null() {
        return std::ptr::null_mut();
    }
    let vtable = *env;
    let new_str: unsafe extern "C" fn(JniEnvPtr, *const c_char) -> JString =
        std::mem::transmute(*vtable.add(IDX_NEW_STRING_UTF));
    let cstr = CString::new(s).unwrap_or_else(|_| CString::new("").unwrap());
    new_str(env, cstr.as_ptr())
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_coreVersion(
    env: JniEnvPtr,
    _class: JClass,
) -> JString {
    string_to_jstring(env, "Rust 0.3.0")
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_normalizeText(
    env: JniEnvPtr,
    _class: JClass,
    input: JString,
) -> JString {
    let text = jstring_to_string(env, input);
    string_to_jstring(env, &matching::normalize_str(&text))
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_cleanTrackTitle(
    env: JniEnvPtr,
    _class: JClass,
    input: JString,
) -> JString {
    let text = jstring_to_string(env, input);
    string_to_jstring(env, &matching::clean_title_str(&text))
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_scoreMatch(
    env: JniEnvPtr,
    _class: JClass,
    q_title: JString,
    q_artist: JString,
    c_title: JString,
    c_artist: JString,
) -> c_int {
    let qt = jstring_to_string(env, q_title);
    let qa = jstring_to_string(env, q_artist);
    let ct = jstring_to_string(env, c_title);
    let ca = jstring_to_string(env, c_artist);
    matching::compute_score(&qt, &qa, &ct, &ca)
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_parseAudiusTracksJson(
    env: JniEnvPtr,
    _class: JClass,
    raw_json: JString,
) -> JString {
    let raw = jstring_to_string(env, raw_json);
    let Ok(doc) = json::parse(&raw) else {
        return string_to_jstring(env, "[]");
    };
    let Some(items) = doc.get("data").and_then(|v| v.as_array()) else {
        return string_to_jstring(env, "[]");
    };
    let mut tracks = Vec::new();
    for item in items {
        let gated = item.get("is_stream_gated").and_then(|v| v.as_bool()).unwrap_or(false);
        let available = item.get("is_available").and_then(|v| v.as_bool()).unwrap_or(true);
        if gated || !available {
            continue;
        }
        let id = item.get_str("id").to_string();
        let title = item.get_str("title").to_string();
        if id.is_empty() || title.is_empty() {
            continue;
        }
        let artist = item.get("user").map(|u| u.get_str("name")).unwrap_or("").to_string();
        let permalink = item.get_str("permalink");
        let page_url = if permalink.starts_with('/') {
            format!("https://audius.co{}", permalink)
        } else {
            "https://audius.co".to_string()
        };
        let artwork_url = item
            .get("artwork")
            .map(|a| {
                let lg = a.get_str("480x480");
                if lg.is_empty() { a.get_str("150x150") } else { lg }
            })
            .unwrap_or("")
            .to_string();
        let duration_sec = item
            .get("duration")
            .and_then(|d| d.as_f64())
            .unwrap_or(0.0) as i32;
        tracks.push(Track {
            id,
            title,
            artist,
            page_url,
            artwork_url,
            duration_sec,
            stream_url: String::new(),
        });
    }
    string_to_jstring(env, &library::tracks_to_json_array(&tracks))
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_parseSpotifyDocumentsJson(
    env: JniEnvPtr,
    _class: JClass,
    joined_docs: JString,
) -> JString {
    let raw = jstring_to_string(env, joined_docs);
    let docs: Vec<String> = raw
        .split("\n---OPENMUSIC_DOC_SEP---\n")
        .map(|s| s.to_string())
        .collect();
    let result = spotify::parse_spotify_export_json(&docs);
    string_to_jstring(env, &result)
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_loadFavoritesJson(
    env: JniEnvPtr,
    _class: JClass,
    dir: JString,
) -> JString {
    let d = jstring_to_string(env, dir);
    let list = library::load_track_list(&d, "favorites.json");
    string_to_jstring(env, &library::tracks_to_json_array(&list))
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_isFavorite(
    env: JniEnvPtr,
    _class: JClass,
    dir: JString,
    track_id: JString,
) -> JBoolean {
    let d = jstring_to_string(env, dir);
    let id = jstring_to_string(env, track_id);
    if library::is_favorite(&d, &id) { 1 } else { 0 }
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_toggleFavorite(
    env: JniEnvPtr,
    _class: JClass,
    dir: JString,
    id: JString,
    title: JString,
    artist: JString,
    page_url: JString,
    artwork_url: JString,
    duration_sec: c_int,
    stream_url: JString,
) -> JBoolean {
    let d = jstring_to_string(env, dir);
    let track = Track {
        id: jstring_to_string(env, id),
        title: jstring_to_string(env, title),
        artist: jstring_to_string(env, artist),
        page_url: jstring_to_string(env, page_url),
        artwork_url: jstring_to_string(env, artwork_url),
        duration_sec,
        stream_url: jstring_to_string(env, stream_url),
    };
    if library::toggle_favorite(&d, track) { 1 } else { 0 }
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_loadHistoryJson(
    env: JniEnvPtr,
    _class: JClass,
    dir: JString,
) -> JString {
    let d = jstring_to_string(env, dir);
    let list = library::load_track_list(&d, "history.json");
    string_to_jstring(env, &library::tracks_to_json_array(&list))
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_recordHistory(
    env: JniEnvPtr,
    _class: JClass,
    dir: JString,
    id: JString,
    title: JString,
    artist: JString,
    page_url: JString,
    artwork_url: JString,
    duration_sec: c_int,
    stream_url: JString,
) {
    let d = jstring_to_string(env, dir);
    let track = Track {
        id: jstring_to_string(env, id),
        title: jstring_to_string(env, title),
        artist: jstring_to_string(env, artist),
        page_url: jstring_to_string(env, page_url),
        artwork_url: jstring_to_string(env, artwork_url),
        duration_sec,
        stream_url: jstring_to_string(env, stream_url),
    };
    library::record_history(&d, track);
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_loadPlaylistsJson(
    env: JniEnvPtr,
    _class: JClass,
    dir: JString,
) -> JString {
    let d = jstring_to_string(env, dir);
    let list = library::load_playlists(&d);
    string_to_jstring(env, &library::playlists_to_json(&list))
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_createPlaylist(
    env: JniEnvPtr,
    _class: JClass,
    dir: JString,
    name: JString,
) {
    let d = jstring_to_string(env, dir);
    let n = jstring_to_string(env, name);
    library::create_playlist(&d, &n);
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_addTrackToPlaylist(
    env: JniEnvPtr,
    _class: JClass,
    dir: JString,
    playlist_name: JString,
    id: JString,
    title: JString,
    artist: JString,
    page_url: JString,
    artwork_url: JString,
    duration_sec: c_int,
    stream_url: JString,
) {
    let d = jstring_to_string(env, dir);
    let pn = jstring_to_string(env, playlist_name);
    let track = Track {
        id: jstring_to_string(env, id),
        title: jstring_to_string(env, title),
        artist: jstring_to_string(env, artist),
        page_url: jstring_to_string(env, page_url),
        artwork_url: jstring_to_string(env, artwork_url),
        duration_sec,
        stream_url: jstring_to_string(env, stream_url),
    };
    library::add_track_to_playlist(&d, &pn, track);
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_removeTrackFromPlaylist(
    env: JniEnvPtr,
    _class: JClass,
    dir: JString,
    playlist_name: JString,
    track_id: JString,
) {
    let d = jstring_to_string(env, dir);
    let pn = jstring_to_string(env, playlist_name);
    let id = jstring_to_string(env, track_id);
    library::remove_track_from_playlist(&d, &pn, &id);
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_deletePlaylist(
    env: JniEnvPtr,
    _class: JClass,
    dir: JString,
    playlist_name: JString,
) {
    let d = jstring_to_string(env, dir);
    let pn = jstring_to_string(env, playlist_name);
    library::delete_playlist(&d, &pn);
}
