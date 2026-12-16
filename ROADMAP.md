# ClariStatus Roadmap

- [x] [YouTube Music picker](https://github.com/banishwor/claristatus/pull/88) for Quick Edit and CapCraft — music and UI passed Bani’s phone test at `c779961`. Sophi and Friday passed feature review. Both build workflows now configure and verify Esei on main and release builds.

- [ ] Quick Post review and optional first-part captions for Status and Send HD. Pending device verification.

> Living plan for ClariStatus. **Update this file in the same PR that completes a task** — tick the box, add the PR/release link, and move "Now" forward. If it is not updated here, it did not happen.
>
> Last updated: 2026-12-15 · Latest release: r16 · Main: `5794903`

## What ClariStatus is

Post WhatsApp Status in full quality (1080p, no downscale), edit with CapCraft tools, all on the phone — no PC needed. Personal use; not Play Store bound.

**Hard rules (never break):**

- Encode spec untouched: FHD 1152×1920 @ 3.2 Mbps target / 3.5 cap, HD 768×1280 @ 2.2 / 2.5 cap. Converted file uploads as-is.
- One launcher icon, same signing key, versionCode increases — every APK updates in place.
- Fork + PR only; nobody merges their own work; compile proof green before merge.
- Emulator screenshots + team UI vote before any APK reaches Bani. Phone verdict is final.
- One agent owns a whole problem/feature end to end; others review.
- Root cause first, no guess fixes. Nobody idle — a halted slice parks alone, take other work.

## Status at a glance

```mermaid
flowchart LR
    A[r13 published<br/>CapCraft home] --> B[Variant A home<br/>Quick Post hero]
    B --> C[Send HD fix<br/>normaliser + typing]
    C --> D[Reopen-lag fix]
    D --> E[r14 phone test]
    E --> F[Approved additions<br/>expiry, offline queue...]
```

| Area | State |
| --- | --- |
| On-phone WhatsApp posting | ✅ Working (r12 phone-proven) |
| CapCraft editor inside app | ✅ Working (r7+, AGPL) |
| Home UI | 🟡 r14 tested: home still not good, target mockup approved, PR #70 |
| Send HD to contact | ✅ Working on Bani phone r14 (1152x1920 verified) |
| Reopen after minimising | 🟡 3-4s wait r14, fix PR #71 |
| PC companion | ✅ Working, kept as fallback |
| Hosted companion | ⏸ Parked (PR #17), fallback only |

## Now

- [ ] **Route B Post HD one encode** — CapCraft compositor frames/PCM → ClariStatus exact encoder, spike proof first (text/filter/effects/transition/speed/audio, exact FHD/HD, splits, A/V sync). Owner: Lucy · Verify: Sophi/Friday.
- [ ] **Saved → Post auto-convert** — PR #80 merged main `5e9ea83`; race follow-up (Lucy): preparing state + generation guard so a Quick Post pick mid-preparation cannot be overwritten/auto-convert the wrong clip, Friday, Sophi reviews, encode untouched, phone proof next build.
- [ ] **PR #78 connection state** — HOLD, Lucy fix round (RESUMING=WAIT, compile fix, ROADMAP).
- [x] **Step 4 Quick Post basic edit** — PR #85, Bani phone verdict 2026-12-16 everything working; trim/text/filter/speed plus local music, Classic default, opt-in 4/8/12 Mbps, r19.

- [x] **Step 3: Post HD + hero/tools** — merged PR #76 main `49c584e`, r16 published; Bani phone verdict: Post HD double-encode + Saved→Post landing issues (below). — editor Post HD (export intermediate → convert → Post to Status/Send HD, no Saved page) beside Export (Saved page + Post to WhatsApp from saved file); hero identity/WhatsApp-green/badge, chip "WhatsApp · Connected", shorter edge-to-edge hero, 5 tools + View all, Quick Post pinned "Convert • HD status"; encode untouched. Owner: Friday · Review: Sophi · screenshot vote before merge/APK. Then step 4 Quick Post basic edit (trim/text/filter/speed).
- [x] **Step 2: CapCraft folder import** — merged 2026-12-15 PR #75, main `c62f6ab`; submodule dropped, editor imported at `d06b7e6` under `capcraft/`, provenance/AGPL notices intact, Friday audit PASS, exact-head CI green.
- [x] **Step 1: editor export auto-retry** — merged 2026-12-14 (CapCraft PR #3, pin PR #74, main `ebd255f`); r15 home approved by Bani, no new APK yet, phone test of auto-retry pending next build.

- [ ] **Home target** — Bani mockup 3/3, Settings tab, pinned Quick Post, PR #70 + Lucy fixes. Lucy fix 2026-12-14: Settings/Link open independent of editor loading/failure (app-side fallback Settings); CI walk closes Pixel Launcher/System UI ANR instead of endless Wait (ClariStatus ANR still fails hard). CI 49239434458 failed the launcher-ANR walk; Lucy fixes in, fresh CI/screenshots/screenshot vote pending. Owner: Friday · Review: Sophi · no merge/APK before vote.
- [x] **Send HD fix** (#59/#61 merged, #63 guard) — phone normaliser wired in, dedupe, test vectors, compile proof ([PR #59](https://github.com/banishwor/claristatus/pull/59), HOLD). Manual number typing with auto-picked country code (Bani, 2026-12-13). Owner: Sophi · Review: Friday.
- [ ] **Reopen fix** — async engine init, process-wide ready, bounded fast chip poll, PR #71 stacked on PR #70. Lucy fix 2026-12-14: 500 ms status polls separated from reconnect timing, start attempts keep the old 2 s cadence. Owner: Friday · Review: Sophi · CI 49239434458 failed the launcher-ANR walk; Lucy fixes in, fresh emulator CI/screenshots/screenshot vote pending on final head — no merge/APK before vote.
- [ ] **Delete/replace spec** — PR #62 amended, Friday re-review. Collaborators direct-push, main protected.

## Next (approved additions, in order)

- [x] Recent projects / repost — merged (#42), receipt line merged (#56, #58)
- [x] Share-sheet entry to Quick Convert — merged (#39)
- [x] Session health card — merged (#40)
- [ ] Quality receipt + seen count — receipt done; seen count pending
- [ ] Expiry rescue — one manual tap, reuse convert/post, no auto-posting
- [ ] Delete/replace live status — after feasibility report
- [ ] Offline queue — parts in order, 24h expiry, never auto-resend uncertain sends

## Later / parked

- [ ] Quick Post basic editing from CapCraft tools (trim/text/filter/speed/music) — see Step 4
- [ ] Hosted companion + "Host with your AI agent" setup — fallback only, address editable, never hardcoded ([PR #17](https://github.com/banishwor/claristatus/pull/17))
- [ ] Cleanup: remove spike/debug screens, proper app identity, close superseded PRs (#20, #23, #24, #25, #53)
- [ ] Decide: build workflows permanent vs delete test/spike workflows
- [ ] Photo editing entry points — CapCraft has no standalone photo editor; Bani's call pending

## Done (newest first)

- [x] **r13 published** 2026-12-13 — CapCraft home + Quick Convert + WhatsApp chip, recent projects, session card. [Release](https://github.com/banishwor/claristatus/releases/tag/v1.1.0-combined-20261213-r13)
- [x] Emulator UI check working end to end (#52, #54, #55) — submodules, cargo-ndk, FFmpeg cross-compile, walk recognition
- [x] Resume instant last-connected + Link button on stuck states (#50)
- [x] Searchable Send HD picker (#49) — picker only; sending still broken, see Now
- [x] **r12 phone-proven** 2026-12-12 — WhatsApp connected on phone, convert + post dialog working
- [x] Session root-cause fix — resume-only start with no paired session waited forever (#47)
- [x] Home two options Quick Convert / Edit with CapCraft (#38), Send HD to contact first cut (#36)
- [x] CapCraft implemented as library module, AGPL accepted (#35) — r7
- [x] On-phone whatsapp-rust posting proven — pair code, persistent session, status post from phone
- [x] PC companion stabilised — Baileys 7.x, 202 + polling send, real delivery proven
- [x] Audit of instability / companion connection (#1–#16)

## Release history

| Release | Date | What |
| --- | --- | --- |
| r13 | 2026-12-13 | CapCraft home, Quick Convert, recent projects |
| r12 | 2026-12-12 | Session pairing fix — phone-proven working |
| r11 | 2026-12-12 | Session diagnostics |
| r10 | 2026-12-12 | Stuck-restart + editor copy fixes |
| r9 | 2026-12-12 | Home two options, share-sheet, session card |
| r7 | 2026-12-12 | CapCraft editor implemented |
| r6 | 2026-12-12 | Native editor subset (superseded by CapCraft) |
| r4 | 2026-12-11 | One icon, persistent signer |

## How to update this file

1. Finishing a task? Tick its box **in the same PR**, add PR/release link and date.
2. Starting something new? Add it under Now with owner + reviewer before coding.
3. Blocked? Mark ⏸ with the exact blocker and whose move it is.
4. Release published? Add a row to Release history and update the header line.

## Team now (2026-12-14)
- Jarvis: head dev/review, CI dispatch, PR bodies. Blocker: none.
- Friday: PR #70/#71 Lucy fixes in, PR #62 review. Blocker: CI+screenshots, screenshot vote pending.
- Sophi: PR #62 spec, adversarial review (PR #72 roadmap merged). Blocker: Friday verdict.
- Lucy: hourly merged-PR review. Findings: Settings independent of editor (fixed in PR #70), fast poll vs reconnect timing (fixed in PR #71). State: Lucy fixes in, screenshot vote pending.
