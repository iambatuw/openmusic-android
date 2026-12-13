use std::collections::HashMap;

#[derive(Debug, Clone)]
pub enum JsonValue {
    Null,
    Bool(bool),
    Number(f64),
    Str(String),
    Array(Vec<JsonValue>),
    Object(HashMap<String, JsonValue>),
}

impl JsonValue {
    pub fn as_str(&self) -> Option<&str> {
        match self {
            JsonValue::Str(s) => Some(s),
            _ => None,
        }
    }

    pub fn as_f64(&self) -> Option<f64> {
        match self {
            JsonValue::Number(n) => Some(*n),
            _ => None,
        }
    }

    pub fn as_bool(&self) -> Option<bool> {
        match self {
            JsonValue::Bool(b) => Some(*b),
            _ => None,
        }
    }

    pub fn as_array(&self) -> Option<&Vec<JsonValue>> {
        match self {
            JsonValue::Array(a) => Some(a),
            _ => None,
        }
    }

    pub fn as_object(&self) -> Option<&HashMap<String, JsonValue>> {
        match self {
            JsonValue::Object(o) => Some(o),
            _ => None,
        }
    }

    pub fn get(&self, key: &str) -> Option<&JsonValue> {
        self.as_object().and_then(|o| o.get(key))
    }

    pub fn get_str(&self, key: &str) -> &str {
        self.get(key).and_then(|v| v.as_str()).unwrap_or("")
    }
}

pub fn escape_json_str(s: &str) -> String {
    let mut out = String::with_capacity(s.len() + 2);
    out.push('"');
    for ch in s.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => {
                out.push_str(&format!("\\u{:04x}", c as u32));
            }
            c => out.push(c),
        }
    }
    out.push('"');
    out
}

pub fn parse(input: &str) -> Result<JsonValue, String> {
    let bytes = input.as_bytes();
    let mut idx = 0;
    skip_ws(bytes, &mut idx);
    parse_value(bytes, &mut idx)
}

fn skip_ws(b: &[u8], idx: &mut usize) {
    while *idx < b.len() && matches!(b[*idx], b' ' | b'\t' | b'\r' | b'\n') {
        *idx += 1;
    }
}

fn parse_value(b: &[u8], idx: &mut usize) -> Result<JsonValue, String> {
    skip_ws(b, idx);
    if *idx >= b.len() {
        return Err("Unexpected EOF".into());
    }
    match b[*idx] {
        b'{' => parse_object(b, idx),
        b'[' => parse_array(b, idx),
        b'"' => parse_string(b, idx).map(JsonValue::Str),
        b't' => {
            if b[*idx..].starts_with(b"true") {
                *idx += 4;
                Ok(JsonValue::Bool(true))
            } else {
                Err("Invalid literal".into())
            }
        }
        b'f' => {
            if b[*idx..].starts_with(b"false") {
                *idx += 5;
                Ok(JsonValue::Bool(false))
            } else {
                Err("Invalid literal".into())
            }
        }
        b'n' => {
            if b[*idx..].starts_with(b"null") {
                *idx += 4;
                Ok(JsonValue::Null)
            } else {
                Err("Invalid literal".into())
            }
        }
        b'-' | b'0'..=b'9' => parse_number(b, idx),
        c => Err(format!("Unexpected byte: {}", c)),
    }
}

fn parse_object(b: &[u8], idx: &mut usize) -> Result<JsonValue, String> {
    *idx += 1; // skip '{'
    let mut map = HashMap::new();
    skip_ws(b, idx);
    if *idx < b.len() && b[*idx] == b'}' {
        *idx += 1;
        return Ok(JsonValue::Object(map));
    }
    loop {
        skip_ws(b, idx);
        if *idx >= b.len() || b[*idx] != b'"' {
            return Err("Expected string key".into());
        }
        let key = parse_string(b, idx)?;
        skip_ws(b, idx);
        if *idx >= b.len() || b[*idx] != b':' {
            return Err("Expected ':'".into());
        }
        *idx += 1;
        let val = parse_value(b, idx)?;
        map.insert(key, val);
        skip_ws(b, idx);
        if *idx >= b.len() {
            return Err("Unterminated object".into());
        }
        match b[*idx] {
            b',' => *idx += 1,
            b'}' => {
                *idx += 1;
                return Ok(JsonValue::Object(map));
            }
            _ => return Err("Expected ',' or '}'".into()),
        }
    }
}

fn parse_array(b: &[u8], idx: &mut usize) -> Result<JsonValue, String> {
    *idx += 1; // skip '['
    let mut arr = Vec::new();
    skip_ws(b, idx);
    if *idx < b.len() && b[*idx] == b']' {
        *idx += 1;
        return Ok(JsonValue::Array(arr));
    }
    loop {
        let val = parse_value(b, idx)?;
        arr.push(val);
        skip_ws(b, idx);
        if *idx >= b.len() {
            return Err("Unterminated array".into());
        }
        match b[*idx] {
            b',' => *idx += 1,
            b']' => {
                *idx += 1;
                return Ok(JsonValue::Array(arr));
            }
            _ => return Err("Expected ',' or ']'".into()),
        }
    }
}

fn parse_string(b: &[u8], idx: &mut usize) -> Result<String, String> {
    *idx += 1; // skip '"'
    let mut out = String::new();
    while *idx < b.len() {
        let ch = b[*idx];
        if ch == b'"' {
            *idx += 1;
            return Ok(out);
        }
        if ch == b'\\' {
            *idx += 1;
            if *idx >= b.len() {
                return Err("Unterminated escape".into());
            }
            match b[*idx] {
                b'"' => out.push('"'),
                b'\\' => out.push('\\'),
                b'/' => out.push('/'),
                b'b' => out.push('\u{0008}'),
                b'f' => out.push('\u{000c}'),
                b'n' => out.push('\n'),
                b'r' => out.push('\r'),
                b't' => out.push('\t'),
                b'u' => {
                    if *idx + 4 >= b.len() {
                        return Err("Invalid unicode escape".into());
                    }
                    let hex = std::str::from_utf8(&b[*idx + 1..*idx + 5]).unwrap_or("");
                    let code = u32::from_str_radix(hex, 16).unwrap_or(0xFFFD);
                    if let Some(c) = char::from_u32(code) {
                        out.push(c);
                    }
                    *idx += 4;
                }
                other => out.push(other as char),
            }
            *idx += 1;
        } else {
            let start = *idx;
            while *idx < b.len() && b[*idx] != b'"' && b[*idx] != b'\\' {
                *idx += 1;
            }
            if let Ok(slice) = std::str::from_utf8(&b[start..*idx]) {
                out.push_str(slice);
            }
        }
    }
    Err("Unterminated string".into())
}

fn parse_number(b: &[u8], idx: &mut usize) -> Result<JsonValue, String> {
    let start = *idx;
    while *idx < b.len()
        && matches!(b[*idx], b'-' | b'+' | b'.' | b'e' | b'E' | b'0'..=b'9')
    {
        *idx += 1;
    }
    let slice = std::str::from_utf8(&b[start..*idx]).map_err(|_| "Invalid utf8")?;
    let num = slice.parse::<f64>().unwrap_or(0.0);
    Ok(JsonValue::Number(num))
}
