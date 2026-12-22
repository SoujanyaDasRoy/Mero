//! This device's Mero ID and the library sync that rides on it: making it, logging in elsewhere, the PIN, the devices
//! list, "log in with your phone", and the merge itself (the phone's LibrarySync.kt, step for step).

use std::{
    collections::HashMap,
    sync::Arc,
    time::Duration,
};

use tokio::sync::Mutex;

use super::{
    api::{IdApi, IdError, Me, OutItem},
    crypto::{self, ItemKeys, LoginKeys, PinKeys},
    state::{LibraryState, SyncItem, hash_of},
    store::{Account, MeroIdStore, SyncState},
};
use crate::data::library::{SyncRow, now_ms};

pub const MAX_PUSH_ITEMS: usize = 1000;
pub const MIN_PASSWORD: usize = 8;

/// A username is 3 to 20 of a-z, 0-9, dot and underscore (the site's rule; case and spaces around it are forgiven). A new
/// password is 8+ characters, not the username, and not one character repeated. Checked before anything is sent.
pub fn check_credentials(username: &str, password: &str) -> Result<(), &'static str> {
    let name = username.trim().to_lowercase();
    if !(3..=20).contains(&name.len()) || !name.chars().all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '_' || c == '.') {
        return Err("A username is 3 to 20 letters, numbers, dots or underscores.");
    }
    if password.chars().count() < MIN_PASSWORD {
        return Err("A password needs at least 8 characters.");
    }
    let first = password.chars().next().unwrap_or_default();
    if password.trim().to_lowercase() == name || password.chars().all(|c| c == first) {
        return Err("Pick a password that isn't your username or one character repeated.");
    }
    Ok(())
}
pub const MAX_PUSH_CHARS: usize = 900_000;

pub struct MeroId {
    pub api: IdApi,
    pub store: MeroIdStore,
    pub state: LibraryState,
    /// What the other devices see this one as ("Windows PC").
    pub device_name: String,
    /// One sync, or one change of Mero ID, at a time.
    busy: Mutex<()>,
}

/// "Log in with your phone", started: what to show, and what to wait with.
pub struct PhoneLogin {
    keys: LoginKeys,
    token: String,
    pub code: String,
    pub expires: i64,
    /// What the QR holds: the code and this computer's public key.
    pub link: String,
    /// Four digits both screens show when the code is typed, so a swapped key is noticed.
    pub check: String,
}

impl MeroId {
    pub fn new(api: IdApi, store: MeroIdStore, state: LibraryState, device_name: String) -> Self {
        Self { api, store, state, device_name, busy: Mutex::new(()) }
    }

    pub fn account(&self) -> Option<Account> {
        self.store.account()
    }

    /// Makes the Mero ID if this device has none, then syncs. Only for when the person asked (`turn_on`).
    pub async fn ensure_and_sync(&self) -> Result<(), IdError> {
        {
            let _one = self.busy.lock().await; // a start and a click at once must not make two Mero IDs
            if self.store.state() == SyncState::On && self.store.account().is_none() {
                self.store.set_state(SyncState::Never); // secrets unreadable: start again
            }
            if self.store.state() == SyncState::Never {
                let code = crypto::new_recovery_code();
                let token = crypto::new_token();
                let username = self.api.sign_up(&ItemKeys::new(&code).proof, &crypto::token_hash(&token), &self.device_name, false).await?;
                self.store.save(&Account { recovery_code: code, token, username });
            }
        }
        self.sync().await
    }

    /// A start-up or timed sync. Only for a device that already has a Mero ID: making one is the person's choice
    /// (`turn_on`, or logging in to the phone's), never something that happens on its own.
    pub async fn sync_if_signed_in(&self) -> Result<(), IdError> {
        if self.store.state() == SyncState::On && self.account().is_some() {
            return self.sync().await;
        }
        Ok(())
    }

    pub async fn turn_on(&self) -> Result<(), IdError> {
        if self.store.state() == SyncState::Off {
            self.store.set_state(SyncState::Never);
        }
        self.ensure_and_sync().await
    }

    /// Choose a username and PIN (or password), or change them. Needs only this device's recovery code.
    pub async fn set_credentials(&self, username: &str, pin: &str) -> Result<(), IdError> {
        let a = self.account().ok_or(IdError::LoggedOut)?;
        let name = username.trim().to_lowercase();
        let keys = PinKeys::new(pin, &name);
        self.api.set_pin(&ItemKeys::new(&a.recovery_code).proof, &name, &keys.auth, &keys.wrap(&a.recovery_code)).await?;
        self.store.set_username(Some(&name));
        Ok(())
    }

    /// Joins an existing Mero ID with its username and PIN; this device's library is merged into it.
    pub async fn log_in(&self, username: &str, pin: &str) -> Result<(), IdError> {
        let name = username.trim().to_lowercase();
        let keys = PinKeys::new(pin, &name);
        let token = crypto::new_token();
        let wrapped = self.api.login(&name, &keys.auth, &crypto::token_hash(&token), &self.device_name).await?;
        let recovery_code = keys.unwrap(&wrapped).map_err(|_| IdError::WrongPin { left: None })?;
        self.switch_to(Account { recovery_code, token, username: Some(name) }).await
    }

    /// Joins an existing Mero ID with its recovery code.
    pub async fn log_in_with_code(&self, code: &str) -> Result<(), IdError> {
        let code = code.trim();
        if !crypto::is_recovery_code(code) {
            return Err(IdError::UnknownCode);
        }
        let token = crypto::new_token();
        let username = self.api.sign_up(&ItemKeys::new(code).proof, &crypto::token_hash(&token), &self.device_name, true).await?;
        self.switch_to(Account { recovery_code: code.into(), token, username }).await
    }

    pub async fn start_phone_login(&self) -> Result<PhoneLogin, IdError> {
        let keys = LoginKeys::generate();
        let token = crypto::new_token();
        let made = self.api.create_login_request(&keys.public_key, &crypto::token_hash(&token), &self.device_name).await?;
        Ok(PhoneLogin {
            link: format!("{}/login/{}#{}", self.api.site, made.code, keys.public_key),
            check: crypto::check(&keys.public_key),
            code: made.code,
            expires: made.expires,
            keys,
            token,
        })
    }

    /// Polls until the phone approves, then joins that Mero ID. False when the request ran out of time.
    pub async fn finish_phone_login(&self, login: PhoneLogin) -> Result<bool, IdError> {
        while now_ms() < login.expires {
            match self.api.login_result(&login.token, &login.code).await {
                Ok(Some(done)) => {
                    let recovery_code = login.keys.open(&done.sealed_code).map_err(|_| IdError::Answer)?;
                    self.switch_to(Account { recovery_code, token: login.token, username: done.username }).await?;
                    return Ok(true);
                }
                Ok(None) | Err(IdError::Network | IdError::Busy) => tokio::time::sleep(Duration::from_secs(2)).await,
                Err(e) => return Err(e),
            }
        }
        Ok(false)
    }

    /// Moves this device to another Mero ID. What this device has is merged into it, never replaced; the Mero ID this
    /// device made by itself is deleted if no other device is in it (its library lives on here and in the new one).
    async fn switch_to(&self, next: Account) -> Result<(), IdError> {
        {
            let _one = self.busy.lock().await;
            let old = self.store.account();
            let alone = match &old {
                Some(o) if o.recovery_code != next.recovery_code => self.api.me(&o.token).await.is_ok_and(|me| me.sessions.len() <= 1),
                _ => false,
            };
            self.store.save(&next);
            self.store.set_since(0);
            let _ = self.state.library.clear_sync_state();
            if let (true, Some(o)) = (alone, old) {
                let _ = self.api.delete(&o.token).await;
            }
        }
        self.sync().await
    }

    pub async fn me(&self) -> Result<Me, IdError> {
        self.api.me(&self.account().ok_or(IdError::LoggedOut)?.token).await
    }

    pub async fn log_out_device(&self, session: i64) -> Result<(), IdError> {
        self.api.log_out(&self.account().ok_or(IdError::LoggedOut)?.token, session).await
    }

    pub async fn log_out_others(&self) -> Result<(), IdError> {
        self.api.log_out_others(&self.account().ok_or(IdError::LoggedOut)?.token).await
    }

    /// Deletes the synced copy and every session; this library stays as it is. Sync stays off.
    pub async fn turn_off(&self) -> Result<(), IdError> {
        let _one = self.busy.lock().await;
        if let Some(a) = self.account() {
            match self.api.delete(&a.token).await {
                Ok(()) | Err(IdError::LoggedOut) => {}
                Err(e) => return Err(e),
            }
        }
        self.store.forget();
        self.store.set_state(SyncState::Off);
        self.state.library.clear_sync_state().map_err(|_| IdError::Answer)
    }

    /// One sync. The failure is also kept for Settings; a log-out from elsewhere stops syncing and keeps the library.
    pub async fn sync(&self) -> Result<(), IdError> {
        let _one = self.busy.lock().await;
        let Some(account) = self.store.account() else { return Ok(()) };
        let result = self.run(&account).await;
        self.store.set_last_error(match &result {
            Ok(()) => None,
            Err(IdError::Quota { .. }) => Some("Copying continues tomorrow"),
            Err(IdError::LoggedOut) => Some("This device was logged out"),
            Err(_) => Some("Not synced yet"),
        });
        match &result {
            Ok(()) => self.store.set_last_synced(now_ms()),
            Err(IdError::LoggedOut) => {
                self.store.forget();
                self.store.set_state(SyncState::Off);
                let _ = self.state.library.clear_sync_state();
            }
            Err(_) => {}
        }
        result
    }

    async fn run(&self, account: &Account) -> Result<(), IdError> {
        let keys = ItemKeys::new(&account.recovery_code);
        let device = self.store.device_id();
        let library = &self.state.library;
        let mut baseline: HashMap<String, SyncRow> = library.sync_state().map_err(|_| IdError::Answer)?.into_iter().map(|r| (r.slot.clone(), r)).collect();
        let mut changed: HashMap<String, SyncRow> = HashMap::new(); // only these are written back: the baseline can be thousands of rows
        let slot_of = |i: &SyncItem| keys.slot(&i.kind, &i.key);
        let snapshot = || self.state.snapshot(&device, now_ms()).into_iter().map(|i| (slot_of(&i), i)).collect::<HashMap<_, _>>();
        let mut set_base = |row: SyncRow, baseline: &mut HashMap<String, SyncRow>| {
            baseline.insert(row.slot.clone(), row.clone());
            changed.insert(row.slot.clone(), row);
        };

        // 1. pull
        let before = snapshot();
        let mut applied: HashMap<String, SyncItem> = HashMap::new();
        let mut since = self.store.since();
        loop {
            let page = self.api.items(&account.token, since).await?;
            for r in &page.items {
                let Some(item) = keys.open(&r.blob).ok().and_then(|j| SyncItem::parse(&j)) else { continue };
                let slot = slot_of(&item);
                if !LibraryState::is_own(&item, &device) {
                    self.state.apply(&item, &device); // another device's plays: only that device writes them
                    continue;
                }
                let local = before.get(&slot).map(SyncItem::hash);
                let known = baseline.get(&slot).map(|b| b.hash.clone());
                let untouched = local == known || (item.kind == "pref" && known.is_none());
                if local.as_deref() == Some(&*item.hash()) {
                    set_base(SyncRow { slot, kind: item.kind.clone(), key: item.key.clone(), hash: item.hash() }, &mut baseline);
                } else if untouched {
                    self.state.apply(&item, &device);
                    applied.insert(slot, item);
                }
            }
            since = page.items.last().map_or(since, |i| i.seq);
            if page.items.is_empty() || since >= page.head {
                break;
            }
        }

        // What the library looks like now. The baseline for an applied slot is the library's own reading of it, so a value
        // stored slightly differently here is not sent back as an edit.
        let after = snapshot();
        for (slot, item) in applied {
            let hash = after.get(&slot).map_or_else(|| hash_of(&item.kind, &item.key, None), SyncItem::hash);
            set_base(SyncRow { slot, kind: item.kind, key: item.key, hash }, &mut baseline);
        }
        library.put_sync_state(&changed.into_values().collect::<Vec<_>>()).map_err(|_| IdError::Answer)?;
        self.store.set_since(since);

        // 2. push: every slot that differs from the baseline, and a tombstone for every baseline slot gone from here
        let mut outgoing: Vec<(String, SyncItem)> = after.iter().filter(|(slot, item)| baseline.get(*slot).map(|b| &b.hash) != Some(&item.hash())).map(|(s, i)| (s.clone(), i.clone())).collect();
        for b in baseline.values() {
            if !after.contains_key(&b.slot) && b.hash != hash_of(&b.kind, &b.key, None) {
                outgoing.push((b.slot.clone(), SyncItem { kind: b.kind.clone(), key: b.key.clone(), value: None }));
            }
        }
        let (mut batch, mut blobs, mut chars) = (Vec::new(), Vec::new(), 0);
        for (slot, item) in outgoing {
            let blob = keys.seal(&item.json(now_ms()));
            if blobs.len() == MAX_PUSH_ITEMS || chars + blob.len() > MAX_PUSH_CHARS {
                self.flush(&account.token, &mut batch, &mut blobs).await?;
                chars = 0;
            }
            chars += blob.len() + 64;
            // the same content always gets the same op, so a batch resent after a lost reply changes nothing
            blobs.push(OutItem { slot: slot.clone(), op: item.hash()[..32].to_owned(), blob });
            batch.push(SyncRow { slot, hash: item.hash(), kind: item.kind, key: item.key });
        }
        self.flush(&account.token, &mut batch, &mut blobs).await
    }

    /// Sends a batch; the baseline moves only once the site has it.
    async fn flush(&self, token: &str, batch: &mut Vec<SyncRow>, blobs: &mut Vec<OutItem>) -> Result<(), IdError> {
        if blobs.is_empty() {
            return Ok(());
        }
        self.api.put(token, blobs).await?;
        self.state.library.put_sync_state(batch).map_err(|_| IdError::Answer)?;
        batch.clear();
        blobs.clear();
        Ok(())
    }
}

/// Shared between the window's commands and the timer that syncs every few minutes.
pub type SharedId = Arc<MeroId>;

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn usernames_and_passwords_are_checked_before_anything_is_sent() {
        assert_eq!(check_credentials("sou.jan", "river stone 42"), Ok(()));
        assert!(check_credentials("ab", "river stone 42").is_err(), "too short a username");
        assert!(check_credentials("Sou Jan", "river stone 42").is_err(), "a space");
        assert!(check_credentials("a_name_that_is_far_too_long", "river stone 42").is_err());
        assert!(check_credentials("sou.jan", "short1").is_err(), "under 8 characters");
        assert!(check_credentials("sou.jan", "Sou.Jan").is_err());
        assert!(check_credentials("soujanya", "SOUJANYA").is_err(), "the username as the password");
        assert!(check_credentials("sou.jan", "aaaaaaaaaa").is_err(), "one character repeated");
        assert_eq!(check_credentials("  Sou.Jan  ", "river stone 42"), Ok(()), "case and spaces around a name are forgiven");
    }

    fn fresh_device(dir: &std::path::Path) -> MeroId {
        let library = std::sync::Arc::new(crate::data::library::Library::in_memory().unwrap());
        let state = LibraryState { library, covers: dir.join("covers") };
        // nothing listens on port 1: a device that tried to make a Mero ID would fail here, and could not reach anyone's real one
        MeroId::new(IdApi::at("http://127.0.0.1:1".into()), MeroIdStore::new(dir.join("mero-id.json")), state, "test PC".into())
    }

    #[tokio::test]
    async fn a_new_device_does_not_make_a_mero_id_by_itself() {
        let dir = tempfile::tempdir().unwrap();
        let id = fresh_device(dir.path());
        assert_eq!(id.sync_if_signed_in().await, Ok(()), "nothing to sync, so nothing to fail");
        assert!(id.account().is_none(), "no Mero ID was made");
        assert_eq!(id.store.state(), SyncState::Never, "so first-run can still offer the phone's");
    }

    #[tokio::test]
    async fn turning_sync_on_is_what_makes_one() {
        let dir = tempfile::tempdir().unwrap();
        let id = fresh_device(dir.path());
        // it tries (and here cannot reach anyone); that it tries is the difference from the start-up sync above
        assert_eq!(id.turn_on().await, Err(IdError::Network));
    }
}
