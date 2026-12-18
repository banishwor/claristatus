//! ClariStatus whatsapp-rust spike harness (JNI, spike only, v2).
//!
//! Assigned slice (Jarvis, #dev): Rust harness side only —
//! counts-only audience/contact-sync observation (fail-closed),
//! pair-code expiry + disconnect/reconnect distinct in nativeState,
//! and an explicit thumbnail interface. Sophi owns Android integration.
//!
//! Guards: spike branch only, no real-number pairing by Friday, no feature
//! building beyond harness wiring until Bani's phone test lands. No quality
//! claim without received-file numbers (see SPIKE-REPORT.md §5).
//!
//! Privacy: contact/audience JIDs are held only inside this process to
//! compute counts and to enforce allow/deny lists at send time. Nothing
//! JID-shaped ever crosses the JNI boundary: every exported string carries
//! counts, mode names, and booleans only.
use std::collections::HashSet;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use whatsapp_rust::pair_code::PairCodeOptions;
use whatsapp_rust::prelude::*;
use whatsapp_rust::upload::UploadOptions;
use whatsapp_rust::wacore::download::MediaType;
use whatsapp_rust::waproto::whatsapp::sync_action_value::status_privacy_action::StatusDistributionMode;
use whatsapp_rust::{StatusPrivacySetting, StatusSendOptions};

/// Spike cap for a JPEG thumbnail. WhatsApp thumbs are small; anything
/// bigger is a wiring bug on the Android side, so fail loudly instead of
/// silently shipping it. Sophi: flag in #dev if real thumbs exceed this.
const MAX_THUMB_BYTES: usize = 512 * 1024;

#[derive(Default)]
struct Shared {
    // Connection / pairing phase. Distinct values, never collapsed:
    // not-started | starting | pair-code-pending | pair-code-expired |
    // pair-code-error | connected | disconnected | logged-out | error
    phase: String,
    phase_since: Option<Instant>,
    last_phase: String,
    pair_code: Option<String>,
    pair_code_issued_at: Option<Instant>,
    pair_code_timeout: Option<Duration>,
    pair_code_refresh_requests: u64,
    connect_count: u64,
    connect_attempts: u64,
    disconnect_count: u64,
    reconnect_count: u64,
    last_disconnect_reason: Option<String>,
    last_error: Option<String>,
    // Counts-only contact/audience observation.
    contacts_seen: HashSet<String>,
    contacts: std::collections::HashMap<String, String>, // jid -> display name, native only
    contact_handles: std::collections::HashMap<String, String>, // random handle -> jid
    contact_updates: u64,
    contact_full_sync_updates: u64,
    contact_removals: u64,
    contact_sync_requests: u64,
    status_privacy_updates: u64,
    status_privacy_full_sync_updates: u64,
}

impl Shared {
    fn pair_code_expired(&self) -> bool {
        match (self.pair_code_issued_at, self.pair_code_timeout) {
            (Some(at), Some(timeout)) => {
                self.phase == "pair-code-pending" && at.elapsed() >= timeout
            }
            _ => false,
        }
    }
    /// Stamp phase_since at the phase EVENT, not when a poll first
    /// observes it, so the stuck-restart clock is honest after the
    /// app was backgrounded (reopen-lag slice).
    fn set_phase(&mut self, phase: &str) {
        if self.phase != phase {
            self.phase = phase.to_string();
            self.last_phase = phase.to_string();
            self.phase_since = Some(Instant::now());
            if phase == "connected" {
                RESTART_ATTEMPTS.store(0, std::sync::atomic::Ordering::SeqCst);
            }
        }
    }
    fn phase_age_s(&self) -> u64 {
        if self.pair_code_expired() {
            // Age of the expired phase runs from the expiry instant.
            let issued = self.pair_code_issued_at.map(|t| t.elapsed()).unwrap_or_default();
            let timeout = self.pair_code_timeout.unwrap_or_default();
            return issued.saturating_sub(timeout).as_secs();
        }
        self.phase_since.map(|t| t.elapsed().as_secs()).unwrap_or(0)
    }
    fn effective_phase(&self) -> &str {
        if self.pair_code_expired() {
            "pair-code-expired"
        } else if self.phase.is_empty() {
            "not-started"
        } else {
            &self.phase
        }
    }
    fn pair_code_remaining_s(&self) -> i64 {
        match (self.pair_code_issued_at, self.pair_code_timeout) {
            (Some(at), Some(timeout)) => {
                let elapsed = at.elapsed().as_secs() as i64;
                (timeout.as_secs() as i64 - elapsed).max(0)
            }
            _ => -1,
        }
    }
}

struct State {
    runtime: tokio::runtime::Runtime,
    client: Option<Arc<Client>>,
    // MUST stay alive: dropping BotHandle aborts the bot task and its
    // callback delivery (whatsapp-rust bot.rs, #[must_use]). The r1 spike
    // dropped it right after spawn(), so the bot died before connecting:
    // phase stuck at "starting", connect_count=0, no pair code, no error.
    _handle: BotHandle,
    shared: Arc<Mutex<Shared>>,
}
static STATE: OnceLock<Mutex<Option<State>>> = OnceLock::new();
fn state() -> &'static Mutex<Option<State>> {
    STATE.get_or_init(|| Mutex::new(None))
}

/// Phases where the in-process bot cannot recover on its own: reusing it
/// would return "ok" and do nothing, leaving no in-app re-pair path.
/// Recoverable phases (starting, pair-code-pending, connected,
/// disconnected) reuse the existing bot, which reconnects internally.
fn is_terminal_phase(phase: &str) -> bool {
    matches!(
        phase,
        "logged-out"
            | "pair-error"
            | "pair-code-error"
            | "pair-code-expired"
            | "connect-failure"
            | "error"
    )
}

static RESTART_ATTEMPTS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
fn stuck_restart(phase: &str, phase_age_s: u64, attempts: u64) -> bool {
    if attempts >= 3 { return false; }
    let backoff = [30u64, 60, 120][attempts.min(2) as usize];
    matches!(phase, "starting" | "disconnected") && phase_age_s >= backoff
}
fn jstr(env: &mut JNIEnv, s: &str) -> jstring {
    env.new_string(s).map(|v| v.into_raw()).unwrap_or(std::ptr::null_mut())
}
fn get_string(env: &mut JNIEnv, v: &JString) -> String {
    env.get_string(v).map(|s| s.into()).unwrap_or_default()
}
fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

/// Audience mode as a stable name. Unknown/absent stays unknown: callers
/// must fail closed, never treat it as "all contacts".
fn audience_mode_name(
    action: &whatsapp_rust::waproto::whatsapp::sync_action_value::StatusPrivacyAction,
) -> &'static str {
    use whatsapp_rust::waproto::protobuf::EnumValue;
    match &action.mode {
        Some(EnumValue::Known(StatusDistributionMode::ALLOW_LIST)) => "allow_list",
        Some(EnumValue::Known(StatusDistributionMode::DENY_LIST)) => "deny_list",
        Some(EnumValue::Known(StatusDistributionMode::CONTACTS)) => "contacts",
        Some(EnumValue::Known(StatusDistributionMode::CLOSE_FRIENDS)) => "close_friends",
        Some(EnumValue::Known(StatusDistributionMode::CUSTOM_LIST)) => "custom_list",
        Some(EnumValue::Unknown(_)) => "unknown",
        // Proto enum is non-exhaustive: any future mode is unknown here
        // and therefore fail-closed at the gate.
        Some(_) => "unknown",
        None => "none",
    }
}

/// Recipient derivation shared by the post gate and counts reporting:
/// user parts of user_jid, empty local-parts dropped, deduped in order.
/// Counts must use this filtered count, not raw user_jid.len(), or a
/// degenerate allow_list like [""] would report fail_closed=false while
/// the gate refuses it.
fn allow_list_recipients(user_jid: &[String]) -> Vec<String> {
    let mut seen = HashSet::new();
    user_jid
        .iter()
        .map(|j| j.split('@').next().unwrap_or(j.as_str()).to_string())
        .filter(|u| !u.is_empty() && seen.insert(u.clone()))
        .collect()
}

/// Counts-reporting twin of audience_gate: fail_closed=false ONLY for an
/// observed allow_list with at least one filtered recipient, exactly the
/// case the post gate accepts. Contacts/deny/unknown/custom/close-friends/
/// none and empty-or-degenerate allow_list all report fail_closed=true so
/// the UI can never enable Post for a mode the native gate would refuse.
/// `recipient_count` must be allow_list_recipients(...).len(), not the
/// raw user_jid length.
fn audience_fail_closed(mode: &str, recipient_count: usize) -> bool {
    mode != "allow_list" || recipient_count == 0
}

/// Fail-closed send gate + recipient derivation (combined app, 11 Dec).
/// Android supplies NO recipients: native derives them from the observed
/// audience so no JID crosses JNI and no manual entry exists. Only
/// allow_list is proven (allow_list=1 on Bani's phone): recipients are
/// exactly its user_jid user parts. Contacts/deny need a proven contact
/// recipient set (contacts_seen completeness unproven) and stay
/// fail-closed, as do unknown/custom/close-friends/none modes.
/// Returns (privacy setting, recipient user parts) or refusal reason.
fn audience_gate(
    action: Option<&whatsapp_rust::waproto::whatsapp::sync_action_value::StatusPrivacyAction>,
) -> Result<(StatusPrivacySetting, Vec<String>), String> {
    let Some(action) = action else {
        return Err(
            "audience unknown (no status_privacy observed yet); refusing to post fail-closed"
                .to_string(),
        );
    };
    match audience_mode_name(action) {
        "allow_list" => {
            let recipients = allow_list_recipients(&action.user_jid);
            if recipients.is_empty() {
                Err("audience allow_list empty; refusing to post fail-closed".to_string())
            } else {
                Ok((StatusPrivacySetting::AllowList, recipients))
            }
        }
        "contacts" | "deny_list" => Err(format!(
            "audience mode {} recipient set unproven (contacts completeness unknown); refusing to post fail-closed",
            audience_mode_name(action)
        )),
        other => Err(format!(
            "audience mode {other} not proven yet; refusing to post fail-closed"
        )),
    }
}

/// Validate a JPEG thumbnail and read its dimensions from the SOF segment.
/// No decode: magic + segment walk only. Returns (width, height).
fn jpeg_dimensions(data: &[u8]) -> Result<(u32, u32), String> {
    if data.len() < 4 || data[0] != 0xFF || data[1] != 0xD8 {
        return Err("thumbnail is not a JPEG (missing SOI)".to_string());
    }
    if data.len() > MAX_THUMB_BYTES {
        return Err(format!(
            "thumbnail {} bytes exceeds spike cap {MAX_THUMB_BYTES}",
            data.len()
        ));
    }
    let mut i = 2usize;
    while i + 4 <= data.len() {
        if data[i] != 0xFF {
            return Err("thumbnail JPEG segment walk failed".to_string());
        }
        let marker = data[i + 1];
        // Standalone markers carry no length.
        if marker == 0xD8 || marker == 0x01 || (0xD0..=0xD7).contains(&marker) {
            i += 2;
            continue;
        }
        if marker == 0xDA {
            break; // SOS: scan data starts, no SOF seen.
        }
        let len = u16::from_be_bytes([data[i + 2], data[i + 3]]) as usize;
        if len < 2 || i + 2 + len > data.len() {
            return Err("thumbnail JPEG segment length invalid".to_string());
        }
        // SOF0/SOF1/SOF2 carry dimensions (exclude DHT/JPG/DAC: C4, C8, CC).
        if (0xC0..=0xCF).contains(&marker) && !matches!(marker, 0xC4 | 0xC8 | 0xCC) {
            if len < 7 {
                return Err("thumbnail JPEG SOF too short".to_string());
            }
            let height = u16::from_be_bytes([data[i + 5], data[i + 6]]) as u32;
            let width = u16::from_be_bytes([data[i + 7], data[i + 8]]) as u32;
            if width == 0 || height == 0 {
                return Err("thumbnail JPEG has zero dimension".to_string());
            }
            return Ok((width, height));
        }
        i += 2 + len;
    }
    Err("thumbnail JPEG has no SOF segment".to_string())
}

/// Start bot. db_path: app-private sqlite path (session persists there;
/// Android side must exclude it from backup/transfer).
/// phone: digits with country code, or empty to resume existing session only.
/// Returns "ok" or "error: ...". Pair code arrives async via nativePairCode();
/// poll nativeState() for phase incl. pair-code-expired / disconnected.
#[no_mangle]
pub extern "system" fn Java_com_claristatus_spike_WaSpike_nativeStart(
    mut env: JNIEnv,
    _class: JClass,
    db_path: JString,
    phone: JString,
) -> jstring {
    let db = get_string(&mut env, &db_path);
    let phone = get_string(&mut env, &phone);
    {
        let mut guard = state().lock().unwrap();
        if let Some(existing) = guard.as_ref() {
            let (phase, stuck) = {
                let g = existing.shared.lock().unwrap();
                let cur = g.effective_phase().to_string();
                let age = g.phase_age_s();
                let attempts = RESTART_ATTEMPTS.load(std::sync::atomic::Ordering::SeqCst);
                let stuck = (phone.trim().is_empty() && stuck_restart(&cur, age, attempts)) || (!phone.trim().is_empty() && matches!(cur.as_str(), "starting" | "disconnected"));
                if stuck {
                    RESTART_ATTEMPTS.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
                }
                (cur, stuck)
            };
            if (is_terminal_phase(&phase) && !phone.trim().is_empty()) || stuck {
                // Re-pair path: take the dead session owner out and drop it
                // OUTSIDE the state lock (dropping the runtime/handle stops
                // the old bot; that must finish before the fresh start below
                // reopens the same sqlite db, and must not block nativeState
                // polls on the state lock meanwhile).
                let old = guard.take();
                drop(guard);
                drop(old);
            } else {
                // Reuse existing session/bot; UI polls nativeState recovery.
                return jstr(&mut env, "ok");
            }
        }
    }
    let shared = Arc::new(Mutex::new(Shared {
        phase: "starting".to_string(),
        phase_since: Some(Instant::now()),
        last_phase: "starting".to_string(),
        ..Default::default()
    }));
    let runtime = match tokio::runtime::Builder::new_multi_thread()
        .worker_threads(2)
        .enable_all()
        .build()
    {
        Ok(r) => r,
        Err(e) => return jstr(&mut env, &format!("error: runtime {e}")),
    };
    let (s_code, s_err, s_refresh, s_events) = (
        shared.clone(),
        shared.clone(),
        shared.clone(),
        shared.clone(),
    );
    let result = runtime.block_on(async move {
        let store = SqliteStore::open(&db)
            .await
            .map_err(|e| anyhow::anyhow!("sqlite: {e}"))?;
        let mut builder = Bot::builder()
            .with_backend(store)
            .on_pair_code(move |code, timeout| {
                let s = s_code.clone();
                async move {
                    let mut g = s.lock().unwrap();
                    g.pair_code = Some(code);
                    g.pair_code_issued_at = Some(Instant::now());
                    g.pair_code_timeout = Some(timeout);
                    g.set_phase("pair-code-pending");
                }
            })
            .on_pair_code_error(move |err, _client| {
                let s = s_err.clone();
                async move {
                    let mut g = s.lock().unwrap();
                    g.set_phase("pair-code-error");
                    g.last_error = Some(format!("{err:?}"));
                }
            })
            .on_pair_code_refresh(move |_force_manual, _client| {
                let s = s_refresh.clone();
                async move {
                    // Do not auto re-request here: Android decides, so a
                    // throttled account is not hammered. Count only.
                    s.lock().unwrap().pair_code_refresh_requests += 1;
                }
            })
            .on_event_for(
                &[
                    EventKind::Connected,
                    EventKind::Disconnected,
                    EventKind::LoggedOut,
                    // Failure kinds: without these a connect-level failure
                    // leaves the screen silent at phase=starting (Friday's
                    // PR #21 review).
                    EventKind::PairError,
                    EventKind::ConnectFailure,
                    EventKind::StreamError,
                    EventKind::ClientOutdated,
                    EventKind::TemporaryBan,
                    EventKind::StreamReplaced,
                    EventKind::ContactUpdate,
                    EventKind::ContactRemoved,
                    EventKind::ContactSyncRequested,
                    EventKind::StatusPrivacyUpdate,
                ],
                move |event, _client| {
                    let s = s_events.clone();
                    async move {
                        let mut g = s.lock().unwrap();
                        match &*event {
                            Event::Connected(_) => {
                                if g.disconnect_count > 0 && g.phase == "disconnected" {
                                    g.reconnect_count += 1;
                                }
                                g.connect_count += 1;
                                g.set_phase("connected");
                                g.pair_code = None;
                            }
                            Event::Disconnected(d) => {
                                g.disconnect_count += 1;
                                // Bot reconnects internally; count the
                                // next attempt so a stuck loop is visible.
                                g.connect_attempts += 1;
                                if g.phase != "logged-out" {
                                    g.set_phase("disconnected");
                                }
                                g.last_disconnect_reason = Some(d.reason.to_string());
                            }
                            Event::LoggedOut(_) => {
                                g.set_phase("logged-out");
                                g.contacts.clear();
                                g.contact_handles.clear();
                            }
                            // Failure events -> phase + last_error, using
                            // only non-identifying fields: PairError also
                            // carries JIDs and several payloads carry the
                            // raw stanza; none of that crosses JNI.
                            Event::PairError(e) => {
                                g.set_phase("pair-error");
                                g.last_error = Some(format!("pair-error: {}", e.error));
                            }
                            Event::ConnectFailure(e) => {
                                g.set_phase("connect-failure");
                                g.last_error = Some(match &e.message {
                                    Some(m) => {
                                        format!("connect-failure: {:?} {m}", e.reason)
                                    }
                                    None => format!("connect-failure: {:?}", e.reason),
                                });
                            }
                            Event::StreamError(e) => {
                                g.set_phase("stream-error");
                                g.last_error = Some(format!("stream-error: {}", e.code));
                            }
                            Event::ClientOutdated(_) => {
                                g.set_phase("client-outdated");
                                g.last_error =
                                    Some("client-outdated: server rejected client version".to_string());
                            }
                            Event::TemporaryBan(e) => {
                                g.set_phase("temporary-ban");
                                g.last_error = Some(format!(
                                    "temporary-ban: {:?} expire={}s",
                                    e.code,
                                    e.expire.as_secs()
                                ));
                            }
                            Event::StreamReplaced(_) => {
                                g.set_phase("stream-replaced");
                                g.last_error = Some(
                                    "stream-replaced: another session took over".to_string(),
                                );
                            }
                            Event::ContactUpdate(c) => {
                                g.contact_updates += 1;
                                if c.from_full_sync {
                                    g.contact_full_sync_updates += 1;
                                }
                                g.contacts_seen.insert(c.jid.to_string());
                                let name = c.action.full_name.clone().filter(|n| !n.trim().is_empty())
                                    .or_else(|| c.action.first_name.clone().filter(|n| !n.trim().is_empty()));
                                match name {
                                    Some(name) => { g.contacts.insert(c.jid.to_string(), name); }
                                    None => { g.contacts.remove(&c.jid.to_string()); }
                                }
                            }
                            Event::ContactRemoved(c) => {
                                g.contact_removals += 1;
                                g.contacts_seen.remove(&c.jid.to_string());
                                g.contacts.remove(&c.jid.to_string());
                            }
                            Event::ContactSyncRequested(_) => {
                                g.contact_sync_requests += 1;
                            }
                            Event::StatusPrivacyUpdate(u) => {
                                g.status_privacy_updates += 1;
                                if u.from_full_sync {
                                    g.status_privacy_full_sync_updates += 1;
                                }
                            }
                            _ => {}
                        }
                    }
                },
            );
        if !phone.is_empty() {
            builder = builder.with_pair_code(PairCodeOptions {
                phone_number: phone,
                ..Default::default()
            });
        }
        let bot = builder
            .build()
            .await
            .map_err(|e| anyhow::anyhow!("build: {e}"))?;
        let handle = bot.spawn();
        let client = handle.client();
        Ok::<_, anyhow::Error>((client, handle))
    });
    match result {
        Ok((client, handle)) => {
            shared.lock().unwrap().connect_attempts = 1;
            *state().lock().unwrap() = Some(State {
                runtime,
                client: Some(client),
                _handle: handle,
                shared,
            });
            jstr(&mut env, "ok")
        }
        Err(e) => {
            shared.lock().unwrap().set_phase("error");
            jstr(&mut env, &format!("error: {e:#}"))
        }
    }
}

/// Drop bot/session owner outside state lock (logout/re-link).
#[no_mangle]
pub extern "system" fn Java_com_claristatus_spike_WaSpike_nativeLogout(
    mut env: JNIEnv,
    _c: JClass,
) -> jstring {
    let old = { state().lock().unwrap().take() };
    drop(old);
    RESTART_ATTEMPTS.store(0, std::sync::atomic::Ordering::SeqCst);
    jstr(&mut env, "ok")
}

/// Current pair code, or "" when none / expired / already connected.
/// Expiry is distinct in nativeState (phase=pair-code-expired); an expired
/// code is never handed out again.
#[no_mangle]
pub extern "system" fn Java_com_claristatus_spike_WaSpike_nativePairCode(
    mut env: JNIEnv,
    _c: JClass,
) -> jstring {
    let guard = state().lock().unwrap();
    let s = guard
        .as_ref()
        .and_then(|st| {
            let g = st.shared.lock().unwrap();
            if g.pair_code_expired() {
                None
            } else {
                g.pair_code.clone()
            }
        })
        .unwrap_or_default();
    jstr(&mut env, &s)
}

/// Distinct-state snapshot, key=value pairs, no JIDs, no pair code.
/// phase is one of not-started/starting/pair-code-pending/pair-code-expired/
/// pair-code-error/connected/disconnected/logged-out/error.
#[no_mangle]
pub extern "system" fn Java_com_claristatus_spike_WaSpike_nativeState(
    mut env: JNIEnv,
    _c: JClass,
) -> jstring {
    let guard = state().lock().unwrap();
    let s = match guard.as_ref() {
        None => "phase=not-started connected=false".to_string(),
        Some(st) => {
            let g = st.shared.lock().unwrap();
            format!(
                "phase={} connected={} pair_code_remaining_s={} pair_code_refresh_requests={} \
                 connect_attempts={} connect_count={} disconnect_count={} reconnect_count={} \
                 last_disconnect_reason={} error={} restart_attempts={} phase_age_s={} next_restart_s={}",
                g.effective_phase(),
                g.phase == "connected",
                g.pair_code_remaining_s(),
                g.pair_code_refresh_requests,
                g.connect_attempts,
                g.connect_count,
                g.disconnect_count,
                g.reconnect_count,
                g.last_disconnect_reason.clone().unwrap_or_default(),
                g.last_error.clone().unwrap_or_default().replace(' ', "_"),
                RESTART_ATTEMPTS.load(std::sync::atomic::Ordering::SeqCst),
                g.phase_age_s(),
                {
                    let age = g.phase_age_s();
                    let att = RESTART_ATTEMPTS.load(std::sync::atomic::Ordering::SeqCst);
                    if matches!(g.effective_phase(), "starting" | "disconnected") && att < 3 {
                        ([30u64, 60, 120][att.min(2) as usize]).saturating_sub(age) as i64
                    } else { -1 }
                },
            )
        }
    };
    jstr(&mut env, &s)
}

/// Counts-only audience/contact-sync observation. No JIDs, no names.
/// audience_observed=false means fail-closed: do not post.
/// contacts_seen is distinct contacts observed via sync this run; its
/// completeness on a fresh companion is exactly what the phone test proves,
/// so completeness is reported as unproven, never assumed.
#[no_mangle]
pub extern "system" fn Java_com_claristatus_spike_WaSpike_nativeAudienceCounts(
    mut env: JNIEnv,
    _c: JClass,
) -> jstring {
    let guard = state().lock().unwrap();
    let Some(st) = guard.as_ref() else {
        return jstr(&mut env, "error: not started");
    };
    let Some(client) = st.client.clone() else {
        return jstr(&mut env, "error: no client");
    };
    let audience = client.status().audience();
    let g = st.shared.lock().unwrap();
    let s = match audience.as_deref() {
        None => format!(
            "audience_observed=false audience_mode=none audience_user_count=0 \
             custom_list_count=0 custom_list_selected_count=0 custom_list_user_count=0 \
             contacts_seen={} contact_updates={} contact_full_sync_updates={} \
             contact_removals={} contact_sync_requests={} status_privacy_updates={} \
             status_privacy_full_sync_updates={} completeness=unproven fail_closed=true",
            g.contacts_seen.len(),
            g.contact_updates,
            g.contact_full_sync_updates,
            g.contact_removals,
            g.contact_sync_requests,
            g.status_privacy_updates,
            g.status_privacy_full_sync_updates,
        ),
        Some(action) => {
            let mode = audience_mode_name(action);
            format!(
                "audience_observed=true audience_mode={mode} audience_user_count={} \
                 custom_list_count={} custom_list_selected_count={} custom_list_user_count={} \
                 contacts_seen={} contact_updates={} contact_full_sync_updates={} \
                 contact_removals={} contact_sync_requests={} status_privacy_updates={} \
                 status_privacy_full_sync_updates={} completeness=unproven fail_closed={}",
                action.user_jid.len(),
                action.custom_lists.len(),
                action
                    .custom_lists
                    .iter()
                    .filter(|l| l.is_selected == Some(true))
                    .count(),
                action
                    .custom_lists
                    .iter()
                    .map(|l| l.user_jid.len())
                    .sum::<usize>(),
                g.contacts_seen.len(),
                g.contact_updates,
                g.contact_full_sync_updates,
                g.contact_removals,
                g.contact_sync_requests,
                g.status_privacy_updates,
                g.status_privacy_full_sync_updates,
                audience_fail_closed(mode, allow_list_recipients(&action.user_jid).len()),
            )
        }
    };
    jstr(&mut env, &s)
}

/// Thumbnail interface check, callable before posting: validates the JPEG
/// Sophi's converter produced and reports bytes + dimensions, no decode.
/// Returns "ok thumb_bytes=N thumb_width=W thumb_height=H" or "error: ...".
#[no_mangle]
pub extern "system" fn Java_com_claristatus_spike_WaSpike_nativeThumbnailInfo(
    mut env: JNIEnv,
    _c: JClass,
    thumb_path: JString,
) -> jstring {
    let thumb = get_string(&mut env, &thumb_path);
    let s = match std::fs::read(&thumb) {
        Ok(data) => match jpeg_dimensions(&data) {
            Ok((w, h)) => format!("ok thumb_bytes={} thumb_width={w} thumb_height={h}", data.len()),
            Err(e) => format!("error: {e}"),
        },
        Err(e) => format!("error: thumbnail read: {e}"),
    };
    jstr(&mut env, &s)
}

/// Post video status. No recipients argument: native derives them from
/// the observed audience (allow_list only, fail-closed otherwise).
/// Thumbnail is required and must be a valid JPEG (see nativeThumbnailInfo);
/// an empty/missing thumbnail is an error, never a silent empty thumb.
/// Audience gate is fail-closed (see audience_gate). width/height are set
/// on the VideoMessage proto (send_raw path); there is no bitrate field in
/// VideoMessage — bitrate lives in the file. Returns evidence incl. upload
/// file_length/file_sha256 hex, audience mode/counts, thumb bytes/dims.
/// That proves bytes uploaded as-is only; quality needs received-file
/// numbers from the phone test.
#[no_mangle]
pub extern "system" fn Java_com_claristatus_spike_WaSpike_nativePostVideoStatus(
    mut env: JNIEnv,
    _c: JClass,
    path: JString,
    thumb_path: JString,
    duration_s: i32,
    caption: JString,
    width: i32,
    height: i32,
) -> jstring {
    let (path, thumb, caption) = (
        get_string(&mut env, &path),
        get_string(&mut env, &thumb_path),
        get_string(&mut env, &caption),
    );
    let guard = state().lock().unwrap();
    let Some(st) = guard.as_ref() else {
        return jstr(&mut env, "error: not started");
    };
    let Some(client) = st.client.clone() else {
        return jstr(&mut env, "error: no client");
    };
    let contacts_seen = st.shared.lock().unwrap().contacts_seen.len();
    let result = st.runtime.block_on(async move {
        if thumb.is_empty() {
            anyhow::bail!("thumbnail required: empty thumb_path");
        }
        let thumbnail = std::fs::read(&thumb)
            .map_err(|e| anyhow::anyhow!("thumbnail read: {e}"))?;
        let (thumb_w, thumb_h) =
            jpeg_dimensions(&thumbnail).map_err(|e| anyhow::anyhow!("{e}"))?;
        let audience = client.status().audience();
        let (privacy, recipient_users) = audience_gate(audience.as_deref())
            .map_err(|e| anyhow::anyhow!("{e}"))?;
        let audience_mode = audience
            .as_deref()
            .map(audience_mode_name)
            .unwrap_or("none");
        let audience_user_count = audience.as_deref().map(|a| a.user_jid.len()).unwrap_or(0);
        let data = std::fs::read(&path)?;
        let upload = client
            .upload(data, MediaType::Video, UploadOptions::new())
            .await
            .map_err(|e| anyhow::anyhow!("upload: {e}"))?;
        let evidence = format!(
            "file_length={} file_sha256={} width={} height={} thumb_bytes={} \
             thumb_width={thumb_w} thumb_height={thumb_h} audience_mode={audience_mode} \
             audience_user_count={audience_user_count} contacts_seen={contacts_seen} \
             recipient_count={}",
            upload.file_length,
            hex(&upload.file_sha256),
            width,
            height,
            thumbnail.len(),
            recipient_users.len(),
        );
        let mut opts = whatsapp_rust::media::VideoOptions::default()
            .with_jpeg_thumbnail(thumbnail)
            .with_duration_seconds(duration_s.max(0) as u32);
        if !caption.is_empty() {
            opts = opts.with_caption(caption);
        }
        let mut msg = whatsapp_rust::media::video_message(upload, opts);
        if let Some(vm) = msg.video_message.as_option_mut() {
            vm.width = Some(width.max(0) as u32);
            vm.height = Some(height.max(0) as u32);
        }
        let recipients: Vec<Jid> = recipient_users.iter().map(|n| Jid::pn(n)).collect();
        let sent = client
            .status()
            .send_raw(msg, &recipients, StatusSendOptions::default().with_privacy(privacy))
            .await
            .map_err(|e| anyhow::anyhow!("send_raw: {e}"))?;
        Ok::<_, anyhow::Error>(format!("ok {evidence} stanza_id={:?}", sent.stanza_id()))
    });
    match result {
        Ok(s) => jstr(&mut env, &s),
        Err(e) => jstr(&mut env, &format!("error: {e:#}")),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_claristatus_spike_WaSpike_nativeVersion(
    mut env: JNIEnv,
    _c: JClass,
) -> jstring {
    jstr(
        &mut env,
        "claristatus-wa-spike 0.3.0 / whatsapp-rust 0.8.0 cb80dfc",
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use whatsapp_rust::waproto::protobuf::EnumValue;
    use whatsapp_rust::waproto::whatsapp::sync_action_value::StatusPrivacyAction;

    fn action(mode: Option<EnumValue<StatusDistributionMode>>, users: &[&str]) -> StatusPrivacyAction {
        let mut a = StatusPrivacyAction::default();
        a.mode = mode;
        a.user_jid = users.iter().map(|s| s.to_string()).collect();
        a
    }
    fn known(m: StatusDistributionMode) -> Option<EnumValue<StatusDistributionMode>> {
        Some(EnumValue::Known(m))
    }

    #[test]
    fn audience_unknown_fails_closed() {
        assert!(audience_gate(None).is_err());
        assert!(audience_gate(Some(&action(None, &[]))).is_err());
        assert!(audience_gate(Some(&action(Some(EnumValue::Unknown(99)), &[]))).is_err());
        assert!(audience_gate(Some(&action(known(StatusDistributionMode::CUSTOM_LIST), &[]))).is_err());
        assert!(audience_gate(Some(&action(known(StatusDistributionMode::CLOSE_FRIENDS), &[]))).is_err());
    }

    #[test]
    fn recipients_derived_from_allow_list_only() {
        let allow = action(
            known(StatusDistributionMode::ALLOW_LIST),
            &["15550000001@s.whatsapp.net", "15550000001@s.whatsapp.net"],
        );
        let (_, recipients) = audience_gate(Some(&allow)).unwrap();
        assert_eq!(recipients, vec!["15550000001".to_string()]);
        let empty_allow = action(known(StatusDistributionMode::ALLOW_LIST), &[]);
        assert!(audience_gate(Some(&empty_allow)).is_err());
        // Contacts/deny recipient sets unproven: fail closed.
        let deny = action(known(StatusDistributionMode::DENY_LIST), &["15550000002@s.whatsapp.net"]);
        assert!(audience_gate(Some(&deny)).is_err());
        let contacts = action(known(StatusDistributionMode::CONTACTS), &[]);
        assert!(audience_gate(Some(&contacts)).is_err());
    }

    #[test]
    fn audience_counts_fail_closed_matches_gate() {
        // Only observed allow_list with a filtered recipient may report
        // fail_closed=false.
        assert!(!audience_fail_closed("allow_list", 1));
        assert!(audience_fail_closed("allow_list", 0));
        for mode in ["contacts", "deny_list", "unknown", "custom_list", "close_friends", "none"] {
            assert!(audience_fail_closed(mode, 3), "{mode} must fail closed");
        }
        // Degenerate allow_lists: raw user_jid is non-empty but filtering
        // (empty local-parts dropped, deduped) leaves no recipients, so
        // counts must fail closed exactly like the gate refuses.
        for users in [&[""][..], &["@s.whatsapp.net"][..], &["", "@s.whatsapp.net"][..]] {
            let a = action(known(StatusDistributionMode::ALLOW_LIST), users);
            assert_eq!(allow_list_recipients(&a.user_jid).len(), 0, "{users:?}");
            assert!(audience_fail_closed(
                "allow_list",
                allow_list_recipients(&a.user_jid).len()
            ));
            assert!(audience_gate(Some(&a)).is_err());
        }
        // Duplicates collapse to one recipient; counts and gate agree.
        let dup = action(
            known(StatusDistributionMode::ALLOW_LIST),
            &["15550000001@s.whatsapp.net", "15550000001@s.whatsapp.net", ""],
        );
        assert_eq!(allow_list_recipients(&dup.user_jid).len(), 1);
        assert!(!audience_fail_closed(
            "allow_list",
            allow_list_recipients(&dup.user_jid).len()
        ));
        assert!(audience_gate(Some(&dup)).is_ok());
    }

    #[test]
    fn pair_code_expiry_is_distinct_phase() {
        let mut g = Shared {
            phase: "pair-code-pending".to_string(),
            pair_code_issued_at: Some(Instant::now() - Duration::from_secs(120)),
            pair_code_timeout: Some(Duration::from_secs(60)),
            ..Default::default()
        };
        assert_eq!(g.effective_phase(), "pair-code-expired");
        assert_eq!(g.pair_code_remaining_s(), 0);
        g.pair_code_issued_at = Some(Instant::now());
        assert_eq!(g.effective_phase(), "pair-code-pending");
        // Connected wins over a stale pair-code clock.
        g.set_phase("connected");
        g.pair_code_issued_at = Some(Instant::now() - Duration::from_secs(120));
        assert_eq!(g.effective_phase(), "connected");
    }

    #[test]
    fn phase_age_stamped_at_event_not_observation() {
        let mut g = Shared {
            phase: "connected".to_string(),
            phase_since: Some(Instant::now() - Duration::from_secs(90)),
            ..Default::default()
        };
        // Disconnect event stamps now: age restarts at the event,
        // however long the previous phase ran unobserved.
        g.set_phase("disconnected");
        assert_eq!(g.phase_age_s(), 0);
        // Re-observing the same phase does not restamp.
        g.phase_since = Some(Instant::now() - Duration::from_secs(45));
        g.set_phase("disconnected");
        assert_eq!(g.phase_age_s(), 45);
        assert!(stuck_restart("disconnected", g.phase_age_s(), 0));
    }

    #[test]
    fn stuck_predicate() {
        assert!(!stuck_restart("starting", 29, 0));
        assert!(stuck_restart("starting", 30, 0));
        assert!(stuck_restart("disconnected", 31, 0));
        assert!(!stuck_restart("connected", 9999, 0));
        assert!(!stuck_restart("pair-code-pending", 9999, 0));
        assert!(!stuck_restart("starting", 59, 1));
        assert!(stuck_restart("starting", 60, 1));
        assert!(!stuck_restart("starting", 9999, 3));
    }
    #[test]
    fn terminal_phases_restart_recoverable_phases_reuse() {
        for phase in [
            "logged-out",
            "pair-error",
            "pair-code-error",
            "pair-code-expired",
            "connect-failure",
            "error",
        ] {
            assert!(is_terminal_phase(phase), "{phase} must restart for re-pair");
        }
        for phase in [
            "not-started",
            "starting",
            "pair-code-pending",
            "connected",
            "disconnected",
        ] {
            assert!(!is_terminal_phase(phase), "{phase} must reuse the bot");
        }
    }

    #[test]
    fn jpeg_dimensions_parses_sof_and_rejects_non_jpeg() {
        // SOI, APP0 (len 4), SOF0 (len 11: prec 8, h=192, w=108, 1 comp), EOI.
        let jpg: Vec<u8> = vec![
            0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x04, 0x00, 0x00, 0xFF, 0xC0, 0x00, 0x0B, 0x08, 0x00,
            0xC0, 0x00, 0x6C, 0x01, 0x01, 0x11, 0x00, 0xFF, 0xD9,
        ];
        assert_eq!(jpeg_dimensions(&jpg).unwrap(), (108, 192));
        assert!(jpeg_dimensions(b"not a jpeg").is_err());
        assert!(jpeg_dimensions(&[0xFF, 0xD8, 0xFF, 0xD9]).is_err());
    }
}

fn random_handle() -> String {
    use std::time::{SystemTime, UNIX_EPOCH};
    let nanos = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0);
    let mut x = (nanos as u64) ^ ((nanos >> 64) as u64) ^ (std::process::id() as u64) << 32;
    x ^= x << 13; x ^= x >> 7; x ^= x << 17;
    format!("c{x:016x}")
}
#[no_mangle]
pub extern "system" fn Java_com_claristatus_spike_WaSpike_nativeContacts(
    mut env: JNIEnv, _c: JClass,
) -> jstring {
    let guard = state().lock().unwrap();
    let Some(st) = guard.as_ref() else { return jstr(&mut env, "error: not started"); };
    let mut shared = st.shared.lock().unwrap();
    if shared.effective_phase() != "connected" {
        return jstr(&mut env, "error: not connected");
    }
    // Stable per session: reuse existing handle per jid, purge removed.
    let live: std::collections::HashSet<String> = shared.contacts.keys().cloned().collect();
    shared.contact_handles.retain(|_, jid| live.contains(jid));
    let mut rows: Vec<String> = Vec::new();
    for (jid, name) in shared.contacts.clone() {
        let handle = match shared.contact_handles.iter().find(|(_, j)| *j == &jid) {
            Some((h, _)) => h.clone(),
            None => {
                let mut h = random_handle();
                while shared.contact_handles.contains_key(&h) { h = random_handle(); }
                shared.contact_handles.insert(h.clone(), jid.clone());
                h
            }
        };
        rows.push(format!("{}\t{}", handle, name.replace(['\t', '\n'], " ")));
    }
    rows.sort();
    jstr(&mut env, &rows.join("\n"))
}
#[no_mangle]
pub extern "system" fn Java_com_claristatus_spike_WaSpike_nativeSendVideoToContact(
    mut env: JNIEnv, _c: JClass,
    handle: JString, path: JString, thumb_path: JString,
    duration_s: i32, caption: JString, width: i32, height: i32,
) -> jstring {
    let (handle, path, thumb, caption) = (
        get_string(&mut env, &handle), get_string(&mut env, &path),
        get_string(&mut env, &thumb_path), get_string(&mut env, &caption));
    let guard = state().lock().unwrap();
    let Some(st) = guard.as_ref() else { return jstr(&mut env, "error: not started"); };
    let Some(client) = st.client.clone() else { return jstr(&mut env, "error: no client"); };
    let jid_str = {
        let shared = st.shared.lock().unwrap();
        if shared.effective_phase() != "connected" {
            return jstr(&mut env, "error: not connected");
        }
        shared.contact_handles.get(&handle)
            .filter(|jid| shared.contacts.contains_key(*jid)).cloned()
    };
    let Some(jid_str) = jid_str else { return jstr(&mut env, "error: stale contact handle"); };
    let result = st.runtime.block_on(async move {
        let thumbnail = std::fs::read(&thumb).map_err(|e| anyhow::anyhow!("thumbnail read: {e}"))?;
        let (thumb_w, thumb_h) = jpeg_dimensions(&thumbnail).map_err(|e| anyhow::anyhow!("{e}"))?;
        let data = std::fs::read(&path)?;
        let upload = client.upload(data, MediaType::Video, UploadOptions::new()).await
            .map_err(|e| anyhow::anyhow!("upload: {e}"))?;
        let evidence = format!("file_length={} file_sha256={} width={} height={} thumb_bytes={} thumb_width={thumb_w} thumb_height={thumb_h}",
            upload.file_length, hex(&upload.file_sha256), width, height, thumbnail.len());
        let mut opts = whatsapp_rust::media::VideoOptions::default()
            .with_jpeg_thumbnail(thumbnail)
            .with_duration_seconds(duration_s.max(0) as u32);
        if !caption.is_empty() { opts = opts.with_caption(caption); }
        let mut msg = whatsapp_rust::media::video_message(upload, opts);
        if let Some(vm) = msg.video_message.as_option_mut() {
            vm.width = Some(width.max(0) as u32);
            vm.height = Some(height.max(0) as u32);
        }
        let jid: Jid = jid_str.parse().map_err(|e| anyhow::anyhow!("jid parse: {e}"))?;
        let sent = client.send_message(jid, msg).await
            .map_err(|e| anyhow::anyhow!("send_message: {e}"))?;
        Ok::<_, anyhow::Error>(format!("ok {evidence} stanza_id={:?}", sent.stanza_id()))
    });
    match result {
        Ok(s) => jstr(&mut env, &s),
        Err(e) => jstr(&mut env, &format!("error: {e:#}")),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_claristatus_spike_WaSpike_nativeRegisterManualContact(
    mut env: JNIEnv, _c: JClass, e164: JString,
) -> jstring {
    let e164 = get_string(&mut env, &e164);
    if e164.len() < 7 || e164.len() > 15 || !e164.chars().all(|c| c.is_ascii_digit()) {
        return jstr(&mut env, "error: invalid number");
    }
    let guard = state().lock().unwrap();
    let Some(st) = guard.as_ref() else { return jstr(&mut env, "error: not started"); };
    let mut shared = st.shared.lock().unwrap();
    if shared.effective_phase() != "connected" { return jstr(&mut env, "error: not connected"); }
    let jid = format!("{e164}@s.whatsapp.net");
    shared.contacts.entry(jid.clone()).or_insert_with(|| e164.clone());
    if let Some((h, _)) = shared.contact_handles.iter().find(|(_, j)| *j == &jid) {
        return jstr(&mut env, h);
    }
    let mut h = random_handle();
    while shared.contact_handles.contains_key(&h) { h = random_handle(); }
    shared.contact_handles.insert(h.clone(), jid);
    jstr(&mut env, &h)
}

/// Stable references are scoped to the installation and paired account.
/// They are NOT send handles. Only a handle in the current native map can send.
#[no_mangle]
pub extern "system" fn Java_com_claristatus_spike_WaSpike_nativeDeliveryDirectory(
    mut env: JNIEnv, _c: JClass, salt: JString,
) -> jstring {
    let salt = get_string(&mut env, &salt);
    if salt.len() != 64 { return jstr(&mut env, ""); }
    let guard = state().lock().unwrap();
    let Some(st) = guard.as_ref() else { return jstr(&mut env, ""); };
    let Some(pn) = st.client.as_ref().and_then(|c| c.pn()) else { return jstr(&mut env, ""); };
    let mut shared = st.shared.lock().unwrap();
    if shared.effective_phase() != "connected" { return jstr(&mut env, ""); }
    let key = ring::hmac::Key::new(ring::hmac::HMAC_SHA256, salt.as_bytes());
    let tag = |value: &str| hex(ring::hmac::sign(&key, value.as_bytes()).as_ref());
    let account = tag(&format!("owner:{pn}"));
    let mut rows = vec![account.clone()];
    let live: HashSet<String> = shared.contacts.keys().cloned().collect();
    shared.contact_handles.retain(|_, jid| live.contains(jid));
    let reverse: std::collections::HashMap<_, _> = shared.contact_handles.iter()
        .map(|(handle, jid)| (jid.clone(), handle.clone())).collect();
    for (jid, name) in shared.contacts.clone() {
        let handle = reverse.get(&jid).cloned().unwrap_or_else(|| {
            let mut h = random_handle();
            while shared.contact_handles.contains_key(&h) { h = random_handle(); }
            shared.contact_handles.insert(h.clone(), jid.clone());
            h
        });
        let token = tag(&format!("{account}:{jid}"));
        let digits = jid.strip_suffix("@s.whatsapp.net").unwrap_or("");
        let tail = if digits.len() >= 7 && digits.bytes().all(|b| b.is_ascii_digit()) {
            &digits[digits.len()-4..]
        } else { "" };
        let label = if name == digits || name.contains('@') { "Contact" } else { &name };
        rows.push(format!("{}\t{}\t{}\t{}", token, handle, tail, label.replace(['\t','\r','\n'], " ")));
    }
    jstr(&mut env, &rows.join("\n"))
}
