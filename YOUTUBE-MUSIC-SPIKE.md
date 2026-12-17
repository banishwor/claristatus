# YouTube Music • draft only

Keep this branch on hold for Sophi, Friday and Bani. No release or test APK handoff.

## Evidence

Source base 5a1fd35. Esei reference [e957dc9](https://github.com/banishwor/esei/tree/e957dc9da4fded0d7047c36a4352199a91b0d273).
Anonymous WEB_REMIX search and visitor bootstrap feed Esei's InnerTubeX
client profiles, player configuration and player cache. Probe media bytes
before accepting an Opus or AAC stream. Fall back to NewPipe. On expired
media responses, renew the URL and restart the partial transfer once per
container to avoid combining bytes from different streams.

Android can use Esei's WebView provider with the Gradle properties
`ESEI_GOOGLE_API_KEY` and `ESEI_REQUEST_KEY`. Both default to empty, so
the provider is off in an unconfigured build. Use only approved public
client parameters since BuildConfig values ship in the app. No user login.
On lucy/youtube-music both CI workflows extract only the two public constants
from the SHA-256 checked Esei source at e957dc9 and verify their presence
in the debug APK. Other branches and local builds keep their existing defaults.
The desktop probe cannot test that provider. Compare Esei and ClariStatus
on the same phone, network and cleared track before attributing the 403.

Standalone JVM network probe with the Android resolver classes, Kotlin 2.3.21,
coroutines 1.11.0 and the published NewPipe jar. The Android build replaces
its Utils class with Esei's compatibility copy for older phones. The probe
does not exercise Android playback or native timeline rendering.

| Query | Results | First video ID | InnerTubeX media | NewPipe media |
| --- | ---: | --- | --- | --- |
| Beethoven Moonlight Sonata | 20 | NbEfWg8VBho | HTTP 403 | HTTP 403 |
| Bach cello suite no 1 | 20 | WDe5PzVNSr8 | HTTP 403 | HTTP 403 |

Both Opus and AAC probes saw HTTP 403. No playable file resulted. Both partials were removed. The reason for the
server refusal is unknown. The unit tests use injected streams for failure
and cache behaviour and cannot establish successful downloads.

## Phone proof before merging

1. Quick Post → Basic edit → Music, and Advanced Editor → Sounds → Your audio.
   Check phone files still work independently offline. Advanced Replace remains local.
2. On rights-cleared material, verify actual bytes, progress, cancel, retry,
   offline cache hit and invalidation. Try API 29 and a current arm64 phone.
   Record client, status and video ID only. Never log signed URLs.
3. Select 12.3 s on a track with audible markers. Compare preview and final
   output at the start and across 30/60 s splits with a 68 s video. Check
   original volume and music mix, speed changes, short audio, seek and undo.
   Advanced inserts at the playhead (end resets to zero) and copies to project
   media. Check project reopen after cache eviction. Verify undo behaviour
   because trim and reposition use separate native commands.
4. Sophi should verify the existing single-pass graph, AAC, 4/8/12 Mbps
   choices and unchanged verification gates on actual output. Friday should
   capture both editors, download failure, retry, preview and mix at 100/130%.
   The automated walk only covers the Quick Edit entry and empty search.
5. Review GPL/AGPL attribution, dependency notices and corresponding source
   before any distribution. Confirm service and music usage rights separately.
