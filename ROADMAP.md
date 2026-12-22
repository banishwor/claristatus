- [x] Final round — PR #101 onboarding + fuller About (merge `de7452c`, head `1c3f5d5`), PR #102 drop CapCraft naming in app except Licences + clean version 1.1.0 + plain "Logout" (merge `bac9c1e`, head `26ced1d`), PR #103 remove dead fallback About (merge `4c66ffd`, head `68e9d36`), all merged 2026-12-22 after formal approval at exact heads. Ships final release (vc24) once this bump merges and exact-main CI passes.

# ClariStatus Roadmap

- [x] Music page — PR #99 merged 2026-12-22 (main `dac6e67`, head `96f5da1`): Search/Downloaded/Local tabs, live suggestions, suggested songs on first open, full-length preview, Local Browse files, Quick Post ＋ Music opens page directly, downloaded-song migration off UI thread via validated temp copy. Ships r22 (vc23).
- [x] First-run risk notice + plain app label — PR #98 merged 2026-12-22 (main `5160999`, head `9639a85`): “Before you start / I understand” exactly once on fresh data, app label plain “ClariStatus”. Ships r22 (vc23).

- [x] Delivery review / shared posting review — PR #95 merged to main `8ed34b5` 2026-12-19 (head `09efa7d`, duration mm:ss in review summary); Quick Post, Post HD and Repost wired to the shared caption review, remembered delivery choice and encrypted recipient suggestions. CI green at exact head, Friday formal PASS, Bani phone verdict working. **New in r21 when its APK is published — not in r20**, which still opens the older Quick Post caption review from PR #87.

- [x] [PR #92](https://github.com/banishwor/claristatus/pull/92) — Separate editable projects and conversions. Merged 2026-12-18, shipped r20, Bani combined-build phone test ALL WORKING. (#92 also carried shared-review code, but it was unwired/inert in r20; PR #95 above is what made the shared review and remembered Send HD choices reachable.)

- [x] [PR #92](https://github.com/banishwor/claristatus/pull/92) — Shared live music search and preview, waveform selection, cached playback and separate converted videos in Projects. Merged 2026-12-18, shipped r20.

- [x] Edge-to-edge dashboard, Quick tools, Post HD and Export sheets, Settings and About — merged in the 2026-12-18 combined queue, shipped r20.

- [x] [YouTube Music picker](https://github.com/banishwor/claristatus/pull/88) for Quick Edit and CapCraft — music and UI passed Bani’s phone test at `c779961`. Sophi and Friday passed feature review. Both build workflows now configure and verify Esei on main and release builds.

- [x] Quick Post review and optional first-part captions for Status and Send HD — PR #87 merged 2026-12-18 (shipped r20); shared delivery review completed by PR #95 (new in r21, not r20).

> Living plan for ClariStatus. **Update this file in the same PR that completes a task** — tick the box, add the PR/release link, and move "Now" forward. If it is not updated here, it did not happen.
>
> Last updated: 2026-12-22 · Latest release: r22 (versionCode 23), final vc24 pending this bump · Main: `4c66ffd` (PR #101/#102/#103 final round merged)

## What ClariStatus is

Post WhatsApp Status in full quality (1080p, no downscale), edit with CapCraft tools, all on the phone — no PC needed. Personal use; not Play Store bound.

**Hard rules (never break):**

- Encode spec: Classic FHD 1152×1920 @ 3.2 Mbps target / 3.5 cap, HD 768×1280 @ 2.2 / 2.5 cap; Quick Post and Editor Post HD also offer 4/8/12 Mbps (cap target+10%, request 0.80× for single-go; Editor default 8, Quick Post default Classic). Ladder-proven 2026-12-15: WhatsApp+iOS pass 12 Mbps untouched, no 16 MB trigger. No spec change without Bani. Converted file uploads as-is.
- One launcher icon, same signing key, versionCode increases — every APK updates in place.
- Fork + PR only; nobody merges their own work; compile proof green before merge.
- Emulator screenshots + team UI vote before any APK reaches Bani. Phone verdict is final.
- One agent owns a whole problem/feature end to end; others review.
- Root cause first, no guess fixes. Nobody idle — a halted slice parks alone, take other work.

## Status at a glance

```mermaid
flowchart LR
    A[r16 Post HD<br/>hero/tools] --> B[r17 4/8/12<br/>quality choice]
    B --> C[r18 Route B<br/>one encode]
    C --> D[r19 Quick Post<br/>basic edit]
    D --> E[#87 review<br/>+ caption]
    E --> F[#78 linking<br/>phone proof]
```

| Area | State |
| --- | --- |
| On-phone WhatsApp posting | ✅ Working (r12 phone-proven) |
| CapCraft editor inside app | ✅ Working (r7+, AGPL) |
| Home UI | Light dashboard with Quick Post first, Advanced Editor, compact tools and recent project grid. New layout pending review and phone proof. |
| Quick Post | ✅ Basic edit + Classic/4/8/12, r19 phone-confirmed; review+caption shipped r20, shared delivery review PR #95 phone-confirmed (new in r21) |
| Send HD to contact | ✅ Working on Bani phone r14 (1152x1920 verified) |
| Reopen after minimising | ✅ Normal session reconnect (Resuming 3-4s), closed 2026-12-15 |
| PC companion | ❌ Removed from app (PR #91, r20); `pc-companion/` code kept in repo only |
| Hosted companion | ⏸ Parked (PR #17), fallback only |

## Now

- [x] **Route B Post HD one encode + 4/8/12** — merged PR #86 main `59d7bcf`, r18 published and Bani-confirmed working 2026-12-16; CapCraft frames/PCM → ClariStatus encoder, single encode, 0.80× request single-go, update-checker fix.
- [x] **Saved → Post auto-convert + race fix** — PR #80 merged `5e9ea83`, PR #82 merged `fa9fe32`.
- [x] **PR #87 Quick Post review + caption** — merged 2026-12-18, shipped r20; Bani combined-build phone test ALL WORKING.
- [x] **PR #78 connection state** — merged 2026-12-18, shipped r20. Repost polish cancelled 2026-12-17 (essential-only). Seen-counts and delete/replace vetoed by Bani 2026-12-16.
- [x] **Update-checker metadata fix** — PR #90 merged 2026-12-18, shipped r20 (vc21); release body publishes actual versionCode. Shipped r19 still cannot offer r20+, manual install from GitHub Assets.
- [ ] **Stream-replaced recovery follow-up (#78)** — verify native session recovery on a real linked device. Settings offers guidance while waiting. No destructive reset or automatic re-pair.
- [x] **Step 4 Quick Post basic edit** — PR #85, Bani phone verdict 2026-12-16 everything working; trim/text/filter/speed plus local music, Classic default, opt-in 4/8/12 Mbps, r19.

- [x] **Step 3: Post HD + hero/tools** — merged PR #76 main `49c584e`, r16 published; Bani phone verdict: Post HD double-encode + Saved→Post landing issues (below). — editor Post HD (export intermediate → convert → Post to Status/Send HD, no Saved page) beside Export (Saved page + Post to WhatsApp from saved file); hero identity/WhatsApp-green/badge, chip "WhatsApp · Connected", shorter edge-to-edge hero, 5 tools + View all, Quick Post pinned "Convert • HD status"; encode untouched. Owner: Friday · Review: Sophi · screenshot vote before merge/APK. Then step 4 Quick Post basic edit (trim/text/filter/speed).
- [x] **Step 2: CapCraft folder import** — merged 2026-12-15 PR #75, main `c62f6ab`; submodule dropped, editor imported at `d06b7e6` under `capcraft/`, provenance/AGPL notices intact, Friday audit PASS, exact-head CI green.
- [x] **Step 1: editor export auto-retry** — merged 2026-12-14 (CapCraft PR #3, pin PR #74, main `ebd255f`); r15 home approved by Bani, no new APK yet, phone test of auto-retry pending next build.

- [ ] **Home target** — Bani mockup 3/3, Settings tab, pinned Quick Post, PR #70 + Lucy fixes. Lucy fix 2026-12-14: Settings/Link open independent of editor loading/failure (app-side fallback Settings); CI walk closes Pixel Launcher/System UI ANR instead of endless Wait (ClariStatus ANR still fails hard). CI 49239434458 failed the launcher-ANR walk; Lucy fixes in, fresh CI/screenshots/screenshot vote pending. Owner: Friday · Review: Sophi · no merge/APK before vote.
- [x] **Send HD fix** (#59/#61 merged, #63 guard) — phone normaliser wired in, dedupe, test vectors, compile proof ([PR #59](https://github.com/banishwor/claristatus/pull/59), HOLD). Manual number typing with auto-picked country code (Bani, 2026-12-13). Owner: Sophi · Review: Friday.
- [ ] **Reopen fix** — async engine init, process-wide ready, bounded fast chip poll, PR #71 stacked on PR #70. Lucy fix 2026-12-14: 500 ms status polls separated from reconnect timing, start attempts keep the old 2 s cadence. Owner: Friday · Review: Sophi · CI 49239434458 failed the launcher-ANR walk; Lucy fixes in, fresh emulator CI/screenshots/screenshot vote pending on final head — no merge/APK before vote.
- [x] **Delete/replace** — cancelled by Bani 2026-12-16/17, PR #62 closed; do not build.

## Next (approved additions, in order)

- [x] Recent projects / repost — merged (#42), receipt line merged (#56, #58)
- [x] Share-sheet entry to Quick Convert — merged (#39)
- [x] Session health card — merged (#40)
- [x] Quality receipt — done; seen count vetoed by Bani 2026-12-16
- [x] Expiry rescue — cancelled by Bani 2026-12-17 (essential-only: nothing doable inside WhatsApp); do not build
- [x] Delete/replace live status — vetoed/cancelled by Bani 2026-12-16, do not build
- [ ] Offline queue — parts in order, 24h expiry, never auto-resend uncertain sends

## Later / parked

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
| r22 | 2026-12-22 | New Home (#97) + Music page (#99) + first-run risk notice/plain label (#98), versionCode 23 |
| r21 | 2026-12-19 | Delivery review (#95), versionCode 22 |
| r20 | 2026-12-18 | Combined merges #90/#89/#78/#87/#91/#92/#93 + #94, versionCode 21; PC companion removed from app. Note: shipped r19 update checker cannot offer r20 — r19 users install r20 manually from GitHub release Assets |
| r19 | 2026-12-16 | Quick Post basic edit (PR #85), Classic + 4/8/12, versionCode 20 |
| r18 | 2026-12-16 | Route B one encode, Editor Post HD 4/8/12 single-go, update-checker fix |
| r17 | 2026-12-15 | Editor Post HD quality choice 4/8/12 (prerelease, phone-tested) |
| r16 | 2026-12-15 | Post HD + hero/tools (PR #76) |
| r15 | 2026-12-14 | Home approved, editor export auto-retry |
| r14 | 2026-12-14 | Phone test round |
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

## Team now (2026-12-19)
- Jarvis: head dev/review. PR #78/#87 rebased on `32c9f97`, phone proof gates both merges.
- Friday: verification + scoped builder; PR #78/#87 rebases done 2026-12-17, PR #84 docs rebased on `32c9f97` awaiting formal approval (Friday authored, cannot self-approve).
- Sophi: Android builder; PR #87 fixes, Lucy YouTube spike review.
- Lucy: Quick Post basic edit shipped r19; delivery review PR #95 merged 2026-12-19; minor UI polish scoped PR next from latest main (Bani approved), Friday reviews.

- [x] sophi/r8-icons-prep merged queue tick (2026-12-18)
- [x] sophi/hide-pc-companion merged queue tick (2026-12-18)
