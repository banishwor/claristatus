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
    pair_code: Option<String>,
    pair_code_issued_at: Option<Instant>,
    pair_code_timeout: Option<Duration>,
    pair_code_refresh_requests: u64,
    connect_count: u64,
    disconnect_count: u64,
    reconnect_count: u64,
    last_disconnect_reason: Option<String>,
    last_error: Option<String>,
    // Counts-only contact/audience observation.
    contacts_seen: HashSet<String>,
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
    // MUST stay alive for as long as the bot should run: dropping the
    // BotHandle aborts the bot task and cancels builder callback delivery
    // (upstream #[must_use] contract). v0.2.0 dropped it at the end of
    // nativeStart, so the connection died instantly and the phone test sat
    // at phase=starting with no pair code and no error. Never drop this
    // except when replacing the whole State on a fresh nativeStart.
    _handle: Option<BotHandle>,
    shared: Arc<Mutex<Shared>>,
}
static STATE: OnceLock<Mutex<Option<State>>> = OnceLock::new();
fn state() -> &'static Mutex<Option<State>> {
    STATE.get_or_init(|| Mutex::new(None))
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

/// Fail-closed send gate. `recipients` are bare phone-digit JID user parts
/// as supplied by the Android side; audience lists may carry full JIDs
/// (`<user>@<server>`), so compare on the user part only, inside native.
/// Returns the stanza privacy setting to send with, or the refusal reason.
fn audience_gate(
    action: Option<&whatsapp_rust::waproto::whatsapp::sync_action_value::StatusPrivacyAction>,
    recipient_users: &[String],
) -> Result<StatusPrivacySetting, String> {
    let Some(action) = action else {
        return Err(
            "audience unknown (no status_privacy observed yet); refusing to post fail-closed"
                .to_string(),
        );
    };
    if recipient_users.is_empty() {
        return Err("no recipients".to_string());
    }
    let listed: HashSet<&str> = action
        .user_jid
        .iter()
        .map(|j| j.split('@').next().unwrap_or(j.as_str()))
        .collect();
    match audience_mode_name(action) {
        "contacts" => Ok(StatusPrivacySetting::Contacts),
        "allow_list" => {
            let outside = recipient_users.iter().filter(|r| !listed.contains(r.as_str())).count();
            if outside > 0 {
                Err(format!(
                    "audience allow_list: {outside} recipient(s) outside the allow list; refusing"
                ))
            } else {
                Ok(StatusPrivacySetting::AllowList)
            }
        }
        "deny_list" => {
            let inside = recipient_users.iter().filter(|r| listed.contains(r.as_str())).count();
            if inside > 0 {
                Err(format!(
                    "audience deny_list: {inside} recipient(s) on the deny list; refusing"
                ))
            } else {
                Ok(StatusPrivacySetting::DenyList)
            }
        }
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
    let shared = Arc::new(Mutex::new(Shared {
        phase: "starting".to_string(),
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
                    g.phase = "pair-code-pending".to_string();
                }
            })
            .on_pair_code_error(move |err, _client| {
                let s = s_err.clone();
                async move {
                    let mut g = s.lock().unwrap();
                    g.phase = "pair-code-error".to_string();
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
                                g.phase = "connected".to_string();
                                g.pair_code = None;
                            }
                            Event::Disconnected(d) => {
                                g.disconnect_count += 1;
                                if g.phase != "logged-out" {
                                    g.phase = "disconnected".to_string();
                                }
                                g.last_disconnect_reason = Some(d.reason.to_string());
                            }
                            Event::LoggedOut(_) => {
                                g.phase = "logged-out".to_string();
                            }
                            Event::ContactUpdate(c) => {
                                g.contact_updates += 1;
                                if c.from_full_sync {
                                    g.contact_full_sync_updates += 1;
                                }
                                g.contacts_seen.insert(c.jid.to_string());
                            }
                            Event::ContactRemoved(c) => {
                                g.contact_removals += 1;
                                g.contacts_seen.remove(&c.jid.to_string());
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
        // Return the handle too: the caller retains it in State (see above).
        Ok::<_, anyhow::Error>((client, handle))
    });
    match result {
        Ok((client, handle)) => {
            *state().lock().unwrap() = Some(State {
                runtime,
                client: Some(client),
                _handle: Some(handle),
                shared,
            });
            jstr(&mut env, "ok")
        }
        Err(e) => {
            shared.lock().unwrap().phase = "error".to_string();
            jstr(&mut env, &format!("error: {e:#}"))
        }
    }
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
                 connect_count={} disconnect_count={} reconnect_count={} \
                 last_disconnect_reason={} error={}",
                g.effective_phase(),
                g.phase == "connected",
                g.pair_code_remaining_s(),
                g.pair_code_refresh_requests,
                g.connect_count,
                g.disconnect_count,
                g.reconnect_count,
                g.last_disconnect_reason.clone().unwrap_or_default(),
                g.last_error.clone().unwrap_or_default(),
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
                !matches!(mode, "contacts" | "allow_list" | "deny_list"),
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

/// Post video status. recipients_csv: phone digits, comma separated.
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
    recipients_csv: JString,
    width: i32,
    height: i32,
) -> jstring {
    let (path, thumb, caption, recips) = (
        get_string(&mut env, &path),
        get_string(&mut env, &thumb_path),
        get_string(&mut env, &caption),
        get_string(&mut env, &recipients_csv),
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
        let recipient_users: Vec<String> = recips
            .split(',')
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .collect();
        let audience = client.status().audience();
        let privacy = audience_gate(audience.as_deref(), &recipient_users)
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
        "claristatus-wa-spike 0.2.1 / whatsapp-rust 0.8.0 cb80dfc",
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
        assert!(audience_gate(None, &["15550000001".into()]).is_err());
        assert!(audience_gate(Some(&action(None, &[])), &["15550000001".into()]).is_err());
        assert!(audience_gate(
            Some(&action(Some(EnumValue::Unknown(99)), &[])),
            &["15550000001".into()]
        )
        .is_err());
        assert!(audience_gate(
            Some(&action(known(StatusDistributionMode::CUSTOM_LIST), &[])),
            &["15550000001".into()]
        )
        .is_err());
        assert!(audience_gate(
            Some(&action(known(StatusDistributionMode::CLOSE_FRIENDS), &[])),
            &["15550000001".into()]
        )
        .is_err());
    }

    #[test]
    fn audience_allow_and_deny_enforced_on_user_part() {
        let allow = action(
            known(StatusDistributionMode::ALLOW_LIST),
            &["15550000001@s.whatsapp.net"],
        );
        assert!(audience_gate(Some(&allow), &["15550000001".into()]).is_ok());
        assert!(audience_gate(Some(&allow), &["15550000002".into()]).is_err());
        let deny = action(
            known(StatusDistributionMode::DENY_LIST),
            &["15550000002@s.whatsapp.net"],
        );
        assert!(audience_gate(Some(&deny), &["15550000001".into()]).is_ok());
        assert!(audience_gate(Some(&deny), &["15550000002".into()]).is_err());
        let contacts = action(known(StatusDistributionMode::CONTACTS), &[]);
        assert!(audience_gate(Some(&contacts), &["15550000001".into()]).is_ok());
        assert!(audience_gate(Some(&contacts), &[]).is_err());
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
        g.phase = "connected".to_string();
        g.pair_code_issued_at = Some(Instant::now() - Duration::from_secs(120));
        assert_eq!(g.effective_phase(), "connected");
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
