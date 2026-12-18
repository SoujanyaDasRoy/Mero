//! Everything secret about Mero ID and library sync. Byte for byte what docs/sync-format.md says and what the phone's
//! SyncCrypto.kt does; the fixed vectors in the tests are the proof.

use aes_gcm::{
    Aes256Gcm, KeyInit, Nonce,
    aead::{Aead, Payload},
};
use base64::{Engine, engine::general_purpose::URL_SAFE_NO_PAD};
use hmac::{Hmac, Mac};
use p256::{PublicKey, SecretKey};
use sha2::{Digest, Sha256};

pub const ALPHABET: &str = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
pub const PIN_ROUNDS: u32 = 310_000;

/// A sealed thing that would not open: wrong key, changed bytes, or not ours at all.
#[derive(Debug, Clone, Copy, PartialEq, Eq, thiserror::Error)]
#[error("this could not be opened")]
pub struct Unreadable;

pub fn b64(bytes: &[u8]) -> String {
    URL_SAFE_NO_PAD.encode(bytes)
}

pub fn un_b64(text: &str) -> Result<Vec<u8>, Unreadable> {
    URL_SAFE_NO_PAD.decode(text.trim_end_matches('=')).map_err(|_| Unreadable)
}

pub fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

pub fn random<const N: usize>() -> [u8; N] {
    let mut bytes = [0u8; N];
    getrandom::fill(&mut bytes).expect("Windows always has randomness");
    bytes
}

/// 24 characters, about 140 bits, unbiased: bytes past the last whole multiple of 57 are drawn again.
pub fn new_recovery_code() -> String {
    let alphabet = ALPHABET.as_bytes();
    let limit = 256 - 256 % alphabet.len();
    let mut code = String::with_capacity(24);
    while code.len() < 24 {
        let [b] = random::<1>();
        if (b as usize) < limit {
            code.push(alphabet[b as usize % alphabet.len()] as char);
        }
    }
    code
}

pub fn is_recovery_code(text: &str) -> bool {
    text.chars().count() == 24 && text.chars().all(|c| ALPHABET.contains(c))
}

pub fn new_token() -> String {
    b64(&random::<32>())
}

pub fn token_hash(token: &str) -> String {
    hex(&Sha256::digest(token.as_bytes()))
}

/// A short random id for this device, used to name its own play history.
pub fn new_device_id() -> String {
    b64(&random::<9>())
}

fn hmac(key: &[u8], data: &[&[u8]]) -> [u8; 32] {
    let mut mac = Hmac::<Sha256>::new_from_slice(key).expect("HMAC takes any key length");
    data.iter().for_each(|d| mac.update(d));
    mac.finalize().into_bytes().into()
}

/// HKDF-SHA256 with an all-zero salt and one 32-byte output block.
fn hkdf(ikm: &[u8], info: &str) -> [u8; 32] {
    hmac(&hmac(&[0; 32], &[ikm]), &[info.as_bytes(), &[1]])
}

/// nonce (12 bytes) followed by AES-256-GCM ciphertext and its 16-byte tag.
fn gcm_seal(key: &[u8; 32], plain: &[u8], aad: &[u8]) -> Vec<u8> {
    let nonce = random::<12>();
    let sealed = Aes256Gcm::new(key.into()).encrypt(&Nonce::from(nonce), Payload { msg: plain, aad }).expect("AES-GCM seals anything this size");
    [&nonce[..], &sealed].concat()
}

fn gcm_open(key: &[u8; 32], sealed: &[u8], aad: &[u8]) -> Result<Vec<u8>, Unreadable> {
    if sealed.len() < 28 {
        return Err(Unreadable);
    }
    let nonce: [u8; 12] = sealed[..12].try_into().expect("12 bytes");
    Aes256Gcm::new(key.into()).decrypt(&Nonce::from(nonce), Payload { msg: &sealed[12..], aad }).map_err(|_| Unreadable)
}

/// The keys the recovery code gives: one seals items, one names their slots, and the proof shows the site the code is known.
pub struct ItemKeys {
    enc: [u8; 32],
    slot_key: [u8; 32],
    pub proof: String,
}

impl ItemKeys {
    pub fn new(recovery_code: &str) -> Self {
        let ikm = recovery_code.as_bytes();
        Self { enc: hkdf(ikm, "mero-enc"), slot_key: hkdf(ikm, "mero-slot"), proof: b64(&hkdf(ikm, "mero-proof")) }
    }

    /// The opaque name the site files an item under: the same thing always gets the same slot.
    pub fn slot(&self, kind: &str, key: &str) -> String {
        let mut name = b64(&hmac(&self.slot_key, &[kind.as_bytes(), b"\n", key.as_bytes()]));
        name.truncate(22);
        name
    }

    pub fn seal(&self, json: &str) -> String {
        b64(&gcm_seal(&self.enc, json.as_bytes(), &[]))
    }

    pub fn open(&self, blob: &str) -> Result<String, Unreadable> {
        String::from_utf8(gcm_open(&self.enc, &un_b64(blob)?, &[])?).map_err(|_| Unreadable)
    }
}

/// The PIN or password, stretched on the device into what the site checks (`auth`) and what locks the recovery code.
pub struct PinKeys {
    pub auth: String,
    wrap: [u8; 32],
}

impl PinKeys {
    pub fn new(pin: &str, username: &str) -> Self {
        let salt = format!("mero-id:{}", username.trim().to_lowercase());
        let mut d = [0u8; 64];
        pbkdf2::pbkdf2::<Hmac<Sha256>>(pin.as_bytes(), salt.as_bytes(), PIN_ROUNDS, &mut d).expect("64 bytes is a valid length");
        Self { auth: b64(&d[..32]), wrap: d[32..].try_into().expect("32 bytes") }
    }

    pub fn wrap(&self, recovery_code: &str) -> String {
        b64(&gcm_seal(&self.wrap, recovery_code.as_bytes(), &[]))
    }

    pub fn unwrap(&self, wrapped: &str) -> Result<String, Unreadable> {
        String::from_utf8(gcm_open(&self.wrap, &un_b64(wrapped)?, &[])?).map_err(|_| Unreadable)
    }
}

fn new_secret() -> SecretKey {
    loop {
        // all but a vanishing share of 32 random bytes are a valid P-256 scalar
        if let Ok(key) = SecretKey::from_slice(&random::<32>()) {
            return key;
        }
    }
}

fn raw(key: &PublicKey) -> Vec<u8> {
    key.to_sec1_bytes().into_vec() // uncompressed for P-256: 0x04 || X || Y
}

fn login_key(secret: &SecretKey, other: &PublicKey) -> [u8; 32] {
    let shared = p256::ecdh::diffie_hellman(secret.to_nonzero_scalar(), other.as_affine());
    hkdf(shared.raw_secret_bytes(), "mero-login")
}

/// This computer's one-off key pair for "Log in with your phone".
pub struct LoginKeys {
    secret: SecretKey,
    pub_raw: Vec<u8>,
    pub public_key: String,
}

impl LoginKeys {
    pub fn generate() -> Self {
        let secret = new_secret();
        let pub_raw = raw(&secret.public_key());
        Self { public_key: b64(&pub_raw), pub_raw, secret }
    }

    /// Reads the recovery code the phone sealed to this computer.
    pub fn open(&self, sealed: &str) -> Result<String, Unreadable> {
        let bytes = un_b64(sealed)?;
        if bytes.len() < 65 + 28 {
            return Err(Unreadable);
        }
        let eph = PublicKey::from_sec1_bytes(&bytes[..65]).map_err(|_| Unreadable)?;
        String::from_utf8(gcm_open(&login_key(&self.secret, &eph), &bytes[65..], &self.pub_raw)?).map_err(|_| Unreadable)
    }
}

/// The recovery code sealed so that only the computer holding `public_key`'s private half can read it (what the phone does).
pub fn seal_to(public_key: &str, recovery_code: &str) -> Result<String, Unreadable> {
    let pc_raw = un_b64(public_key)?;
    let pc = PublicKey::from_sec1_bytes(&pc_raw).map_err(|_| Unreadable)?;
    let eph = new_secret();
    let sealed = gcm_seal(&login_key(&eph, &pc), recovery_code.as_bytes(), &pc_raw);
    Ok(b64(&[raw(&eph.public_key()), sealed].concat()))
}

/// Four digits both screens show when the code is typed instead of scanned, so a swapped key is noticed.
pub fn check(public_key: &str) -> String {
    let h = Sha256::digest(un_b64(public_key).unwrap_or_default());
    format!("{:04}", u16::from_be_bytes([h[0], h[1]]) % 10_000)
}

#[cfg(test)]
mod tests {
    use super::*;

    const R: &str = "ABCDEFGHJKLMNPQRSTUVWXYZ";

    #[test]
    fn matches_the_published_vectors() {
        let keys = ItemKeys::new(R);
        assert_eq!(keys.proof, "qkrRdOPVXUixDae-7fgNurQSPRTgfmZ2QVhJ2fiE3DY");
        assert_eq!(keys.slot("like", "dQw4w9WgXcQ"), "tuajHreRB8fWpD-Z71XY4O");
        assert_eq!(PinKeys::new("123456", "sou.jan").auth, "oHlZLOW73pr5wlQwCChtjHV47EZK-kagUuALN07ug2I");
        assert_eq!(check(&format!("B{}", "A".repeat(86))), "3023");
        assert_eq!(token_hash("test"), "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08");
    }

    #[test]
    fn what_is_sealed_opens_only_with_its_key() {
        let keys = ItemKeys::new(R);
        let blob = keys.seal(r#"{"k":"like"}"#);
        assert_eq!(keys.open(&blob).unwrap(), r#"{"k":"like"}"#);
        assert_eq!(ItemKeys::new("ZYXWVUTSRQPNMLKJHGFEDCBA").open(&blob), Err(Unreadable));
        let pin = PinKeys::new("123456", "sou.jan");
        assert_eq!(pin.unwrap(&pin.wrap(R)).unwrap(), R);
        assert!(PinKeys::new("654321", "sou.jan").unwrap(&pin.wrap(R)).is_err());
    }

    #[test]
    fn a_phone_can_seal_the_code_to_this_computer() {
        let pc = LoginKeys::generate();
        assert_eq!(pc.public_key.len(), 87);
        assert!(pc.public_key.starts_with('B'));
        assert_eq!(pc.open(&seal_to(&pc.public_key, R).unwrap()).unwrap(), R);
        assert!(LoginKeys::generate().open(&seal_to(&pc.public_key, R).unwrap()).is_err());
    }

    #[test]
    fn recovery_codes_use_only_the_alphabet() {
        let code = new_recovery_code();
        assert!(is_recovery_code(&code));
        assert!(!is_recovery_code("ABCDEFGHJKLMNPQRSTUVWXY0"));
        assert_eq!(new_token().len(), 43);
    }
}
