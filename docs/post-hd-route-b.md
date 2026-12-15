# Post HD verification record

Draft rebased onto 5e9ea83. Android acceptance remains open.

## Local evidence

- The existing concat-export suite passed 47 tests. Run from capcraft/src with `cargo test --locked -p concat-export --lib`.
- With FFmpeg and a working compositor, run `cargo test --locked -p concat-export --lib direct_status -- --ignored --nocapture`. The new test passed with 30 moving 64×64 RGBA frames and 192000 PCM bytes (48000 stereo sample frames, signed 16-bit). The synthetic source used 2× speed and concat.mono. Rejecting the first picture aborted the sink. Only the input MP4 remained in the fixture directory. This proves native delivery, leaving visual filter accuracy and Android delivery open.
- 25 isolated Kotlin tests passed with Media3 1.5.0 and stubs for the generated bridge and posting UI. StatusStreamTest covers 14400 preset and duration combinations, queue cancellation and rolling bitrate detection. For 2250 frames the planner produced 900/900/450 FHD and 1800/450 HD. The existing splitter merged a 30-frame tail and kept a 45-frame tail separate. These are planned counts. The final dialog layout and handoff import cleanup followed this run.
- The ffprobe checker was exercised with synthetic files only. The host capcraft-android check was interrupted. Generated bindings, a full Android build, CI, screenshots and device measurements are outstanding.

## Required before approval

Sophi and Friday should record the exact build SHA, device, MediaCodec name, logs, screenshots and measurements. Jarvis coordinates review. Use synthetic media and stop before sending.

1. Build with fresh UniFFI bindings. In a 75-second project use asymmetric top and bottom text, a monochrome section, a visible effect, a transition across 30 seconds, 2× footage, source audio and a mixed second track. Place matching flashes and clicks around 30 and 60 seconds. Compare decoded frames with the preview for each tool, orientation and crop. Repeat with landscape, rotated portrait, muted media and no sound.
2. Trace the native sink and codec creation. Verify one final video encoding session per part and no intermediate movie, CapCraft encoder or conversion screen. Check Export separately with custom quality and Saved.
3. Collect the cache files before dismissing review. Run the following from the repository root, in timeline order.

       python3 scripts/check_post_hd.py FHD 2250 f1.mp4 f2.mp4 f3.mp4
       python3 scripts/check_post_hd.py HD 2250 h1.mp4 h2.mp4

   Attach JSON and DirectStatus logs for every part. Check FHD 1152×1920 at 3200000 target and 3500000 ceiling, HD 768×1280 at 2200000 target and 2500000 ceiling, 30 fps, AVC High 4.2 for FHD (1152x1920 exceeds Level 4.1 macroblock limits) and High 4.1 for HD, first sync frame and one-second GOP, AAC 44100 Hz with 128000 requested. VBR targets are requests. The guard rejects mean video rates above the ceiling; rolling one-second peak is logged/reported only, matching the old Quick Post encoder (normal VBR keyframe bursts cross the cap at a correct mean). It cannot force a hardware encoder to respect that limit. Measure high-motion cases.
4. Check boundary skew start within 50 ms, end within 120 ms (AAC padding tail) and separately measure flash/click alignment before and after each cut. Inspect for missing or repeated content. The checker cannot establish content sync or encode count.
5. Cancel under load and between parts. Force decoder failure and codec rejection. Check no partial outputs, no posting, no automatic fallback, a responsive editor and successful retry after recovery. Record memory and elapsed time on device.

— Lucy
