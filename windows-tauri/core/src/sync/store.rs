//! What this device holds of its Mero ID: a small JSON file kept out of any backup, the same file the C# app kept
//! (%APPDATA%\Mero\mero-id.json). The recovery code and session token are sealed with Windows' own per-user protection
//! (DPAPI), so a copy of the file on another account or PC opens nothing.

use std::{
    path::PathBuf,
    sync::Mutex,
};

use serde_json::{Map, Value, json};

use super::crypto::{self, b64, un_b64};

/// What this device holds of its Mero ID.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Account {
    pub recovery_code: String,
    pub token: String,
    pub username: Option<String>,
}

/// Never: no Mero ID made yet. On: syncing. Off: the person turned sync off (or was logged out); nothing is made again.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SyncState {
    Never,
    On,
    Off,
}

pub struct MeroIdStore {
    path: PathBuf,
    data: Mutex<Option<Map<String, Value>>>,
}

impl MeroIdStore {
    pub fn new(path: PathBuf) -> Self {
        Self { path, data: Mutex::new(None) }
    }

    fn read<T>(&self, f: impl FnOnce(&Map<String, Value>) -> T) -> T {
        let mut data = self.data.lock().unwrap();
        f(data.get_or_insert_with(|| std::fs::read(&self.path).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default()))
    }

    fn set(&self, pairs: &[(&str, Value)]) {
        self.read(|_| ());
        let mut data = self.data.lock().unwrap();
        let map = data.as_mut().expect("read just now");
        for (k, v) in pairs {
            map.insert((*k).to_owned(), v.clone());
        }
        let _ = std::fs::create_dir_all(self.path.parent().expect("a folder")).and_then(|()| std::fs::write(&self.path, Value::Object(map.clone()).to_string()));
    }

    fn text(&self, key: &str) -> Option<String> {
        self.read(|m| m.get(key)?.as_str().map(str::to_owned))
    }

    fn number(&self, key: &str) -> i64 {
        self.read(|m| m.get(key).and_then(Value::as_i64).unwrap_or(0))
    }

    pub fn state(&self) -> SyncState {
        match self.text("state").as_deref() {
            Some("On") => SyncState::On,
            Some("Off") => SyncState::Off,
            _ => SyncState::Never,
        }
    }

    pub fn set_state(&self, state: SyncState) {
        self.set(&[("state", json!(format!("{state:?}")))]);
    }

    pub fn account(&self) -> Option<Account> {
        let (r, t) = (self.text("recovery")?, self.text("token")?);
        Some(Account { recovery_code: dpapi::open(&r)?, token: dpapi::open(&t)?, username: self.text("username") })
    }

    pub fn save(&self, a: &Account) {
        self.set(&[("recovery", json!(dpapi::seal(&a.recovery_code))), ("token", json!(dpapi::seal(&a.token))), ("username", json!(a.username)), ("state", json!("On"))]);
    }

    pub fn set_username(&self, name: Option<&str>) {
        self.set(&[("username", json!(name))]);
    }

    pub fn forget(&self) {
        self.set(&[("recovery", Value::Null), ("token", Value::Null), ("username", Value::Null), ("since", json!(0))]);
    }

    pub fn device_id(&self) -> String {
        self.text("device").unwrap_or_else(|| {
            let id = crypto::new_device_id();
            self.set(&[("device", json!(id))]);
            id
        })
    }

    pub fn since(&self) -> i64 {
        self.number("since")
    }

    pub fn set_since(&self, seq: i64) {
        self.set(&[("since", json!(seq))]);
    }

    pub fn last_synced(&self) -> i64 {
        self.number("synced")
    }

    pub fn set_last_synced(&self, at: i64) {
        self.set(&[("synced", json!(at))]);
    }

    /// Shown in Settings: why the last sync didn't finish, or None.
    pub fn last_error(&self) -> Option<String> {
        self.text("error")
    }

    pub fn set_last_error(&self, why: Option<&str>) {
        self.set(&[("error", json!(why))]);
    }
}

/// Scrambles text so that only this Windows user can read it back.
pub fn protect(plain: &str) -> String {
    dpapi::seal(plain)
}

pub fn unprotect(sealed: &str) -> Option<String> {
    dpapi::open(sealed.trim())
}

#[cfg(windows)]
mod dpapi {
    use windows::Win32::{
        Foundation::{HLOCAL, LocalFree},
        Security::Cryptography::{CRYPT_INTEGER_BLOB, CRYPTPROTECT_UI_FORBIDDEN, CryptProtectData, CryptUnprotectData},
    };

    use super::{b64, un_b64};

    fn run(input: &[u8], protect: bool) -> Option<Vec<u8>> {
        let blob = CRYPT_INTEGER_BLOB { cbData: input.len() as u32, pbData: input.as_ptr() as *mut u8 };
        let mut out = CRYPT_INTEGER_BLOB::default();
        // SAFETY: the input outlives the call; Windows allocates the output, which is copied and then freed with LocalFree.
        unsafe {
            if protect {
                CryptProtectData(&blob, None, None, None, None, CRYPTPROTECT_UI_FORBIDDEN, &mut out).ok()?;
            } else {
                CryptUnprotectData(&blob, None, None, None, None, CRYPTPROTECT_UI_FORBIDDEN, &mut out).ok()?;
            }
            let bytes = std::slice::from_raw_parts(out.pbData, out.cbData as usize).to_vec();
            let _ = LocalFree(Some(HLOCAL(out.pbData.cast())));
            Some(bytes)
        }
    }

    pub fn seal(plain: &str) -> String {
        b64(&run(plain.as_bytes(), true).expect("Windows protects data for the signed-in user"))
    }

    pub fn open(sealed: &str) -> Option<String> {
        String::from_utf8(run(&un_b64(sealed).ok()?, false)?).ok()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A file the C# app wrote (MERO_ID_FROM_CSHARP points at it): Windows users stay signed in across the switch.
    #[test]
    fn reads_what_the_csharp_app_sealed() {
        let Ok(path) = std::env::var("MERO_ID_FROM_CSHARP") else { return };
        let store = MeroIdStore::new(path.into());
        let a = store.account().expect("DPAPI opens what .NET's ProtectedData sealed");
        assert_eq!((a.recovery_code.as_str(), a.token.as_str(), a.username.as_deref()), ("ABCDEFGHJKLMNPQRSTUVWXYZ", "tok-from-csharp", Some("sou.jan")));
        assert_eq!((store.state(), store.since(), store.device_id()), (SyncState::On, 7, "dev123".to_owned()));
    }

    #[test]
    fn keeps_the_account_sealed_and_readable_again() {
        let dir = std::env::temp_dir().join(format!("mero-id-{}", crypto::new_device_id()));
        let path = dir.join("mero-id.json");
        let store = MeroIdStore::new(path.clone());
        assert_eq!((store.state(), store.account()), (SyncState::Never, None));
        let a = Account { recovery_code: "ABCDEFGHJKLMNPQRSTUVWXYZ".into(), token: "t0ken".into(), username: Some("sou.jan".into()) };
        store.save(&a);
        store.set_since(42);
        let raw = std::fs::read_to_string(&path).unwrap();
        assert!(!raw.contains("ABCDEFGH") && !raw.contains("t0ken"), "secrets are sealed on disk");
        let again = MeroIdStore::new(path);
        assert_eq!((again.account(), again.state(), again.since()), (Some(a), SyncState::On, 42));
        assert_eq!(again.device_id(), again.device_id());
        again.forget();
        assert_eq!(again.account(), None);
        let _ = std::fs::remove_dir_all(dir);
    }
}
