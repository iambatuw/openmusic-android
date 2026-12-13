use std::ffi::{CStr, CString};
use std::os::raw::{c_char, c_int, c_void};

type JniEnvPtr = *mut *const *const c_void;
type JClass = *mut c_void;
type JString = *mut c_void;

// Standard Android/JVM JNINativeInterface vtable indices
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

/// Normalizes text to lowercase ASCII alphanumeric tokens separated by single spaces.
fn normalize_str(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut last_was_space = true;
    for ch in input.chars() {
        let mapped = match ch {
            'ç' | 'Ç' => 'c',
            'ğ' | 'Ğ' => 'g',
            'ı' | 'İ' | 'î' | 'ï' | 'í' | 'ì' => 'i',
            'ö' | 'Ö' | 'ô' | 'ò' | 'ó' => 'o',
            'ş' | 'Ş' => 's',
            'ü' | 'Ü' | 'û' | 'ù' | 'ú' => 'u',
            'á' | 'à' | 'â' | 'ä' | 'ã' => 'a',
            'é' | 'è' | 'ê' | 'ë' => 'e',
            'ñ' => 'n',
            _ => ch,
        };
        for lc in mapped.to_lowercase() {
            if lc.is_ascii_alphanumeric() {
                out.push(lc);
                last_was_space = false;
            } else if !last_was_space {
                out.push(' ');
                last_was_space = true;
            }
        }
    }
    out.trim().to_string()
}

/// Strips common release/feature suffixes like "(feat. ...)", "[Remastered]", "- Live".
fn clean_title_str(raw: &str) -> String {
    let mut cleaned = String::with_capacity(raw.len());
    let mut depth_paren = 0i32;
    let mut depth_bracket = 0i32;
    let mut buf = String::new();

    for ch in raw.chars() {
        match ch {
            '(' => {
                if depth_paren == 0 && depth_bracket == 0 {
                    buf.clear();
                }
                depth_paren += 1;
                buf.push(ch);
            }
            ')' => {
                if depth_paren > 0 {
                    depth_paren -= 1;
                    buf.push(ch);
                    if depth_paren == 0 && depth_bracket == 0 {
                        let lower = buf.to_lowercase();
                        let is_tag = lower.contains("feat")
                            || lower.contains("ft.")
                            || lower.contains("remaster")
                            || lower.contains("official")
                            || lower.contains("audio")
                            || lower.contains("video")
                            || lower.contains("explicit")
                            || lower.contains("deluxe")
                            || lower.contains("bonus");
                        if !is_tag {
                            cleaned.push_str(&buf);
                        }
                        buf.clear();
                    }
                } else {
                    cleaned.push(ch);
                }
            }
            '[' => {
                if depth_paren == 0 && depth_bracket == 0 {
                    buf.clear();
                }
                depth_bracket += 1;
                buf.push(ch);
            }
            ']' => {
                if depth_bracket > 0 {
                    depth_bracket -= 1;
                    buf.push(ch);
                    if depth_paren == 0 && depth_bracket == 0 {
                        let lower = buf.to_lowercase();
                        let is_tag = lower.contains("feat")
                            || lower.contains("ft.")
                            || lower.contains("remaster")
                            || lower.contains("official")
                            || lower.contains("audio")
                            || lower.contains("video")
                            || lower.contains("explicit")
                            || lower.contains("deluxe");
                        if !is_tag {
                            cleaned.push_str(&buf);
                        }
                        buf.clear();
                    }
                } else {
                    cleaned.push(ch);
                }
            }
            _ => {
                if depth_paren > 0 || depth_bracket > 0 {
                    buf.push(ch);
                } else {
                    cleaned.push(ch);
                }
            }
        }
    }

    if !buf.is_empty() {
        cleaned.push_str(&buf);
    }

    let lower = cleaned.to_lowercase();
    for marker in [
        " - remaster",
        " - live",
        " - acoustic",
        " - radio edit",
        " - single version",
        " - album version",
    ] {
        if let Some(idx) = lower.find(marker) {
            cleaned.truncate(idx);
            break;
        }
    }

    cleaned.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// Computes a 0..100 match confidence score between a source track and an Audius candidate.
fn compute_score(q_title: &str, q_artist: &str, c_title: &str, c_artist: &str) -> i32 {
    let qt = normalize_str(&clean_title_str(q_title));
    let qa = normalize_str(q_artist);
    let ct = normalize_str(&clean_title_str(c_title));
    let ca = normalize_str(c_artist);

    if qt.is_empty() || ct.is_empty() {
        return 0;
    }

    let title_score = if ct == qt {
        60
    } else if ct.contains(&qt) || qt.contains(&ct) {
        42
    } else {
        let q_words: Vec<&str> = qt.split_whitespace().collect();
        let c_words: Vec<&str> = ct.split_whitespace().collect();
        let overlap = q_words.iter().filter(|w| c_words.contains(w)).count();
        ((overlap * 35) / q_words.len().max(1)) as i32
    };

    let artist_score = if !qa.is_empty() && !ca.is_empty() {
        if ca == qa {
            40
        } else if ca.contains(&qa) || qa.contains(&ca) {
            30
        } else {
            let q_words: Vec<&str> = qa.split_whitespace().collect();
            let c_words: Vec<&str> = ca.split_whitespace().collect();
            let overlap = q_words.iter().filter(|w| c_words.contains(w)).count();
            ((overlap * 25) / q_words.len().max(1)) as i32
        }
    } else {
        0
    };

    (title_score + artist_score).clamp(0, 100)
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_coreVersion(
    env: JniEnvPtr,
    _class: JClass,
) -> JString {
    string_to_jstring(env, "Rust 0.2.0")
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_normalizeText(
    env: JniEnvPtr,
    _class: JClass,
    input: JString,
) -> JString {
    let text = jstring_to_string(env, input);
    let normalized = normalize_str(&text);
    string_to_jstring(env, &normalized)
}

#[no_mangle]
pub unsafe extern "system" fn Java_rocks_openmusic_android_NativeCore_cleanTrackTitle(
    env: JniEnvPtr,
    _class: JClass,
    input: JString,
) -> JString {
    let text = jstring_to_string(env, input);
    let cleaned = clean_title_str(&text);
    string_to_jstring(env, &cleaned)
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
    compute_score(&qt, &qa, &ct, &ca)
}
