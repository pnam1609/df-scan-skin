use js_sys::{Array, ArrayBuffer, Date, Object, Reflect, Uint8Array};
use wasm_bindgen::{JsCast, JsValue};
use wasm_bindgen_futures::JsFuture;
use web_sys::{Crypto, CryptoKey, Pbkdf2Params, SubtleCrypto};
use worker::{Error, Result};

/// Cloudflare Workers WebCrypto PBKDF2-SHA256 runs natively in C++ (avoids 10ms WASM CPU cap).
const PBKDF2_ITERATIONS: u32 = 100_000;
const PBKDF2_KEY_BITS: u32 = 256;

pub fn now_ms() -> i64 {
    Date::now() as i64
}

fn get_crypto() -> Result<Crypto> {
    let global = js_sys::global();
    let val = Reflect::get(&global, &JsValue::from_str("crypto"))
        .map_err(|_| Error::RustError("globalThis.crypto unavailable".into()))?;
    val.dyn_into::<Crypto>()
        .map_err(|_| Error::RustError("globalThis.crypto is not a Crypto instance".into()))
}

fn subtle() -> Result<SubtleCrypto> {
    Ok(get_crypto()?.subtle())
}

pub fn random_hex(num_bytes: usize) -> Result<String> {
    let crypto = get_crypto()?;
    let mut buf = vec![0u8; num_bytes];
    crypto
        .get_random_values_with_u8_array(&mut buf)
        .map_err(|e| Error::RustError(format!("getRandomValues failed: {e:?}")))?;
    Ok(hex::encode(buf))
}

pub fn new_id(prefix: &str) -> Result<String> {
    Ok(format!("{}_{}", prefix, random_hex(12)?))
}

pub async fn sha256_hex(input: &str) -> Result<String> {
    let s = subtle()?;
    let data = Uint8Array::from(input.as_bytes());
    let promise = s
        .digest_with_str_and_buffer_source("SHA-256", &data)
        .map_err(|e| Error::RustError(format!("digest failed: {e:?}")))?;
    let js_buf = JsFuture::from(promise)
        .await
        .map_err(|e| Error::RustError(format!("digest await failed: {e:?}")))?;
    let ab: ArrayBuffer = js_buf
        .dyn_into()
        .map_err(|_| Error::RustError("digest output not ArrayBuffer".into()))?;
    let bytes = Uint8Array::new(&ab).to_vec();
    Ok(hex::encode(bytes))
}

pub async fn hash_password(password: &str) -> Result<(String, String)> {
    let salt_hex = random_hex(16)?;
    let hash_hex = derive_pbkdf2_hex(password, &salt_hex).await?;
    Ok((hash_hex, salt_hex))
}

pub async fn verify_password(password: &str, expected_hash_hex: &str, salt_hex: &str) -> Result<bool> {
    let actual = derive_pbkdf2_hex(password, salt_hex).await?;
    Ok(constant_time_eq(actual.as_bytes(), expected_hash_hex.as_bytes()))
}

async fn derive_pbkdf2_hex(password: &str, salt_hex: &str) -> Result<String> {
    let salt_bytes = hex::decode(salt_hex)
        .map_err(|_| Error::RustError("invalid salt hex".into()))?;
    let s = subtle()?;

    let key_data = Uint8Array::from(password.as_bytes());
    let usages = Array::new();
    usages.push(&JsValue::from_str("deriveBits"));

    let import_promise = s
        .import_key_with_str("raw", &key_data, "PBKDF2", false, &usages)
        .map_err(|e| Error::RustError(format!("importKey failed: {e:?}")))?;
    let base_key: CryptoKey = JsFuture::from(import_promise)
        .await
        .map_err(|e| Error::RustError(format!("importKey await failed: {e:?}")))?
        .dyn_into()
        .map_err(|_| Error::RustError("importKey did not return CryptoKey".into()))?;

    let salt_arr = Uint8Array::from(salt_bytes.as_slice());
    let hash_alg = Object::new();
    Reflect::set(&hash_alg, &JsValue::from_str("name"), &JsValue::from_str("SHA-256"))
        .map_err(|_| Error::RustError("set hash alg failed".into()))?;

    let params = Pbkdf2Params::new("PBKDF2", &hash_alg, PBKDF2_ITERATIONS, &salt_arr);
    let bits_promise = s
        .derive_bits_with_object(&params, &base_key, PBKDF2_KEY_BITS)
        .map_err(|e| Error::RustError(format!("deriveBits failed: {e:?}")))?;
    let ab: ArrayBuffer = JsFuture::from(bits_promise)
        .await
        .map_err(|e| Error::RustError(format!("deriveBits await failed: {e:?}")))?
        .dyn_into()
        .map_err(|_| Error::RustError("deriveBits output not ArrayBuffer".into()))?;
    Ok(hex::encode(Uint8Array::new(&ab).to_vec()))
}

pub fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (x, y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}
