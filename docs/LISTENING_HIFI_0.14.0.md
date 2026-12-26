# Nana 0.14.0 (19): Listening Activity and high-fidelity audio

**Not run on a phone.** Everything below was checked on a computer. 120 FPS, battery, real headphones, Bluetooth, USB DACs, vendor decoders and screen-off recording are unverified.

## 1. Listening Activity

| Topic | How it works |
|---|---|
| Time | Elapsed real time (`elapsedRealtime`) while the service's player really plays. Positions are never used, so seeking adds nothing and 2x speed counts as real minutes. |
| Not counted | Pause, buffering, end, errors, suppressed playback, parties, private listening. |
| Stretch | One song, one local clock hour, one speed, one output. Cut exactly at each hour, so also at midnight; also when the time zone changes or the clock is set. |
| Safety | Written every 20 s and at each pause, song change and service stop. The same row is replaced, so nothing counts twice. After a crash at most the last 20 s are missing; downtime is never added. |
| Session | Five quiet minutes start a new one. |
| Play | Once per playing, at 30 s or half the song. A repeat is a new playing. |
| Active day | At least 1 minute. Days without data neither count nor break a streak. |
| Comparison | An unfinished period is compared with the same part of the previous one. No percentage when that part is empty or was not recorded. |
| Goal days | Judged by the goal that is set now. |
| Party | Never recorded. |

**Storage.** The brief suggested adding tables to `luma.db`. Listening history is in a separate file, `listening.db`, because `luma.db` is part of Android's cloud backup and the history should stay on the phone. `listening.db` is excluded from cloud backup and is not in Nana's backup file; it can be exported as CSV. `luma.db` moves from version 2 to 3 with one new table (`audio_info`).

**Migration check.** A version 2 database with rows in all eight tables was opened by the new version: every row is identical afterwards. Version 1 to 3 also passes.

**Speed with 300,000 stretches** (computer, not phone): Home 2 ms, week 22 ms, year 147 ms, all time 662 ms, records 191 ms. All off the main thread.

## 2. Format detection and playback

Read from the file's own headers; name, extension and MIME type are ignored. 26 files made with ffmpeg were compared with ffprobe: codec, sample rate, channels, bit depth, duration and bitrate agree within the tolerances in `AudioProbeTest`. 1,560 randomly damaged files did not crash it.

| Format | Recognized | Playback in 0.14.0 | Checked here |
|---|---|---|---|
| MP3 (CBR, VBR) | yes | Android decoder | detection |
| AAC-LC, HE-AAC, HE-AAC v2, xHE-AAC | yes | Android decoder (xHE-AAC from Android 9) | LC with real files; the others only from hand-written headers |
| Opus, Ogg Vorbis | yes | Android decoder | detection |
| FLAC, Ogg FLAC | yes | Android decoder; on Android 8.0 it depends on the phone | detection |
| ALAC, 16 to 32-bit, mono and stereo | yes | **Nana's own decoder**, if the phone has none | samples identical to ffmpeg (16 and 24-bit) |
| WAV PCM 16/24/32-bit and float | yes | direct | 16 and 24-bit identical up to AudioTrack |
| AIFF / AIFC PCM 16/24/32-bit | yes | **Nana's own reader** | 16 and 24-bit identical up to AudioTrack |
| WavPack, APE, DSD (DSF/DFF), TAK, TTA, Musepack, WMA | yes | **no**; the app says so | WavPack detection |
| ALAC with more than 2 channels | yes | no | |

**Hi-Res rule:** lossless, at least 24 bits and more than 48 kHz, both read from the file. 24-bit / 48 kHz is shown as Lossless with its exact numbers.

HE-AAC from old encoders that do not announce it at 24 kHz or less is shown as plain "AAC".

## 3. Output

- Files over 16 bits go to Android as 32-bit float, which holds all 24 bits. In simulation the 24-bit samples were identical after AudioTrack. No resampling in Nana.
- Speed, pitch and skip silence need Media3's 16-bit path; then the file is rounded to 16 bits and the panel says so.
- If the precise path fails, Nana goes on at the same place with 16 bits.

| Mode | Behaviour |
|---|---|
| Automatic | More than 16 bits on headphones and external devices, 16 bits on the phone speaker |
| High Fidelity | More than 16 bits on every output |
| Pure Audio | High Fidelity with equalizer, bass, normalization, speed, pitch, skip silence and fades bypassed; saved settings are untouched |
| Compatibility | 16 bits, Android's own software decoders first |

**Bit-perfect USB (Android 14+).** Requested only for a DAC mode with exactly the same encoding, rate and channels. Because Media3 1.4.1 opens 16-bit or float outputs only, it works for 16-bit files, and for 24-bit files only if the DAC offers float. "Active" appears only when Android confirms the mode and nothing changes the signal. Never tried on hardware.

**Bluetooth codec.** Android gives ordinary apps no reliable way to read it, so the panel says it is unknown.

## 4. Before and after

Same journeys on 0.13.0 and 0.14.0. After the first frame there are still 0 recompositions of the player, seek bar, dock and screens, and 0 redraws of the lists behind the player.

| Journey | KB per frame 0.13 | KB per frame 0.14 |
|---|---|---|
| open | 89 | 96 |
| drag | 17 | 17 |
| lyricsOpen | 102 | 102 |
| lyricsNextLine | 13 | 13 |
| lyricsPlayingSameLine | 3 | 3 |
| lyricsSeekBack | 13 | 13 |
| lyricsToQueue | 93 | 94 |
| flingClose | 27 | 27 |
| interruptedOpen | 22 | 23 |

APK size: +0.3 MB (28.8 MB).

## 5. Dependencies, licenses, permissions

- No new library and no new native code. The WebRTC libraries are byte-identical to 0.13.0.
- The ALAC decoder is written for Nana after the bitstream of Apple's reference decoder (Apache License 2.0); credited under Licenses.
- Obsidian Music (GPL-3.0) was read as a behavioural reference at the given revision. No code was copied.
- New permission: `MODIFY_AUDIO_SETTINGS`. It is a normal permission without a prompt; Android 14+ requires it for bit-perfect requests.

## 6. Checks

Final run on the code in the APK: 500 tests, 477 passed, 1 failed, 22 skipped (21 only record films, 1 needs an older test runtime).

The one failure, `PlaybackClockTest`, looked at the player before the restored song was ready. The same delay was measured on 0.13.0; with a short wait added to the test it passes. One widget test failed once in an earlier full run and passed alone and in the final run.

New in this version: 83 tests for listening time, calendars, reports, migration, formats, decoding, playback and screens. Lint: 0 errors, 380 warnings.

APK: `app.Nana`, versionCode 19, not debuggable, same signing certificate as 0.13.0.

## 7. Not included or limited

- No own FLAC decoder, and no WavPack, APE or DSD playback.
- Most of Nana outside the new screens, lyrics and Party is still English only.
- Genres appear only for songs that were played and carry a genre tag.
- Device benchmarks `listeningDashboardScroll` and `audioSignalPath` compile but have not been run.
