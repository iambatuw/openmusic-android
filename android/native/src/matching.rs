/// Normalizes text (including Turkish characters) to lowercase ASCII tokens.
pub fn normalize_str(input: &str) -> String {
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
pub fn clean_title_str(raw: &str) -> String {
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
                        if !is_noise_tag(&buf) {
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
                        if !is_noise_tag(&buf) {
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
        " - akustik",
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

fn is_noise_tag(tag: &str) -> bool {
    let lower = tag.to_lowercase();
    lower.contains("feat")
        || lower.contains("ft.")
        || lower.contains("remaster")
        || lower.contains("official")
        || lower.contains("audio")
        || lower.contains("video")
        || lower.contains("explicit")
        || lower.contains("deluxe")
        || lower.contains("bonus")
        || lower.contains("akustik")
}

/// Computes a 0..100 match confidence score between a source track and a candidate.
pub fn compute_score(q_title: &str, q_artist: &str, c_title: &str, c_artist: &str) -> i32 {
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
