//! The Mero ID and library routes of the share site (docs/sync-format.md §7). Failures are typed.

use std::time::Duration;

use reqwest::{Client, Method};
use serde::Deserialize;
use serde_json::{Value, json};

pub const SITE: &str = "https://meroapp.pages.dev";

#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
pub enum IdError {
    /// The site no longer knows this device's session: logged out elsewhere, or the Mero ID was deleted.
    #[error("This device was logged out of the Mero ID.")]
    LoggedOut,
    #[error("Wrong username or password.")]
    WrongPin { left: Option<i64> },
    #[error("Too many wrong tries. Try again later.")]
    Locked { retry_at: i64 },
    #[error("That username is taken.")]
    UsernameTaken,
    /// The day's sync allowance is used up; the rest goes tomorrow.
    #[error("Copying continues tomorrow.")]
    Quota { retry_at: i64 },
    /// No Mero ID has the recovery code that was typed (a log-in, not a sign-up).
    #[error("No Mero ID has that recovery code.")]
    UnknownCode,
    #[error("That code has expired or was already used.")]
    Gone,
    #[error("Mero's share site is busy. Try again later.")]
    Busy,
    #[error("Couldn't reach Mero's share site. Check your connection.")]
    Network,
    #[error("Mero's share site gave an answer Mero couldn't read.")]
    Answer,
}

#[derive(Debug, Clone, PartialEq, Eq, Deserialize, serde::Serialize)]
pub struct Session {
    pub id: i64,
    pub name: String,
    pub seen: i64,
    pub current: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Deserialize, serde::Serialize)]
pub struct Me {
    pub username: Option<String>,
    pub sessions: Vec<Session>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct RemoteItem {
    pub seq: i64,
    pub blob: String,
}

#[derive(Debug, Clone, Deserialize)]
pub struct ItemPage {
    pub head: i64,
    pub items: Vec<RemoteItem>,
}

#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize)]
pub struct OutItem {
    pub slot: String,
    pub op: String,
    pub blob: String,
}

#[derive(Debug, Clone, Deserialize)]
pub struct LoginRequestMade {
    pub code: String,
    pub expires: i64,
}

#[derive(Debug, Clone, Deserialize)]
pub struct LoginApproved {
    #[serde(rename = "sealed")]
    pub sealed_code: String,
    pub username: Option<String>,
}

pub struct IdApi {
    http: Client,
    pub site: String,
}

impl IdApi {
    /// The live site, or the one MERO_SITE names (a local copy, for testing without touching anyone's Mero ID).
    pub fn new() -> Self {
        Self::at(std::env::var("MERO_SITE").unwrap_or_else(|_| SITE.to_owned()))
    }

    pub fn at(site: String) -> Self {
        Self { http: Client::builder().timeout(Duration::from_secs(30)).build().expect("a client"), site: site.trim_end_matches('/').to_owned() }
    }

    async fn send(&self, method: Method, path: &str, token: Option<&str>, body: Option<Value>) -> Result<Value, IdError> {
        let mut req = self.http.request(method, format!("{}{path}", self.site));
        if let Some(t) = token {
            req = req.bearer_auth(t);
        }
        if let Some(b) = body {
            req = req.json(&b);
        }
        let res = req.send().await.map_err(|_| IdError::Network)?;
        let status = res.status().as_u16();
        let text = res.text().await.map_err(|_| IdError::Network)?;
        let json: Option<Value> = serde_json::from_str(&text).ok();
        let error = json.as_ref().and_then(|j| j["error"].as_str()).unwrap_or_default();
        let number = |k: &str| json.as_ref().and_then(|j| j[k].as_i64());
        match status {
            200..300 => json.or_else(|| text.trim().is_empty().then_some(Value::Null)).ok_or(IdError::Answer),
            401 if error == "unauthorised" => Err(IdError::LoggedOut),
            401 => Err(IdError::WrongPin { left: number("left") }),
            409 => Err(IdError::UsernameTaken),
            404 if error == "unknown" => Err(IdError::UnknownCode),
            404 => Err(IdError::Gone),
            429 if error == "locked" => Err(IdError::Locked { retry_at: number("retryAt").unwrap_or(0) }),
            429 if error == "quota" => Err(IdError::Quota { retry_at: number("retryAt").unwrap_or(0) }),
            429 => Err(IdError::Busy),
            _ => Err(IdError::Network),
        }
    }

    fn parse<T: for<'de> Deserialize<'de>>(v: Value) -> Result<T, IdError> {
        serde_json::from_value(v).map_err(|_| IdError::Answer)
    }

    /// Makes a Mero ID, or with `existing` only joins one: an unknown code is `UnknownCode`, never a new ID.
    pub async fn sign_up(&self, proof: &str, session_hash: &str, name: &str, existing: bool) -> Result<Option<String>, IdError> {
        let v = self.send(Method::POST, "/api/id", None, Some(json!({ "proof": proof, "session": session_hash, "name": name, "existing": existing }))).await?;
        Ok(v["username"].as_str().map(str::to_owned))
    }

    pub async fn login(&self, username: &str, auth: &str, session_hash: &str, name: &str) -> Result<String, IdError> {
        let v = self.send(Method::POST, "/api/id/login", None, Some(json!({ "username": username, "auth": auth, "session": session_hash, "name": name }))).await?;
        v["wrapped"].as_str().map(str::to_owned).ok_or(IdError::Answer)
    }

    pub async fn set_pin(&self, proof: &str, username: &str, auth: &str, wrapped: &str) -> Result<(), IdError> {
        self.send(Method::POST, "/api/id/pin", None, Some(json!({ "proof": proof, "username": username, "auth": auth, "wrapped": wrapped }))).await.map(drop)
    }

    pub async fn me(&self, token: &str) -> Result<Me, IdError> {
        Self::parse(self.send(Method::GET, "/api/id", Some(token), None).await?)
    }

    pub async fn log_out(&self, token: &str, session_id: i64) -> Result<(), IdError> {
        self.send(Method::DELETE, &format!("/api/id/sessions/{session_id}"), Some(token), None).await.map(drop)
    }

    pub async fn log_out_others(&self, token: &str) -> Result<(), IdError> {
        self.send(Method::DELETE, "/api/id/sessions", Some(token), None).await.map(drop)
    }

    pub async fn delete(&self, token: &str) -> Result<(), IdError> {
        self.send(Method::DELETE, "/api/id", Some(token), None).await.map(drop)
    }

    pub async fn items(&self, token: &str, since: i64) -> Result<ItemPage, IdError> {
        Self::parse(self.send(Method::GET, &format!("/api/lib?since={since}"), Some(token), None).await?)
    }

    pub async fn put(&self, token: &str, items: &[OutItem]) -> Result<i64, IdError> {
        let v = self.send(Method::POST, "/api/lib", Some(token), Some(json!({ "items": items }))).await?;
        v["head"].as_i64().ok_or(IdError::Answer)
    }

    /// This computer asks to be let in; the phone approves.
    pub async fn create_login_request(&self, public_key: &str, token_hash: &str, name: &str) -> Result<LoginRequestMade, IdError> {
        Self::parse(self.send(Method::POST, "/api/login", None, Some(json!({ "pub": public_key, "token": token_hash, "name": name }))).await?)
    }

    /// None while the phone has not approved yet.
    pub async fn login_result(&self, token: &str, code: &str) -> Result<Option<LoginApproved>, IdError> {
        let v = self.send(Method::GET, &format!("/api/login/{code}/result"), Some(token), None).await?;
        if v.get("sealed").is_some_and(|s| !s.is_null()) { Self::parse(v).map(Some) } else { Ok(None) }
    }
}

impl Default for IdApi {
    fn default() -> Self {
        Self::new()
    }
}
