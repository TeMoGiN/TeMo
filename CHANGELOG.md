# Changelog

## 1.1.19 — 2026-12-13

- New «فيديوهات مشابهة» screen in the menu: paste a link, and the app searches YouTube for the same video name and for the same actor, then shows both lists. A tapped row lands on the main screen with its qualities already fetched, ready to download. With no actor named, the second list is the source channel's own videos.
- The actor field fills itself when the title or the description carries a credit line («بطولة …», "starring …"), and it stays editable, so the search follows whatever he types.
- The last list is kept, so the screen opens on the previous results. Long-press a row to copy its link.
- The search runs on the same on-device engine as everything else: no key, no account, no server. When YouTube refuses the engine, the screen offers the same search in the browser.

## 1.1.18 — 2026-12-11

- The total is now only a number the server states: the size the extractor reports for the stream, or, when it reports none, the file's own Content-Length asked for with a HEAD request against the media URL before the transfer starts. For a clip that stated size is scaled by the section's share of the video's length.
- The rate-based estimate is gone completely. No total is inferred from how fast bytes arrive, so the total cannot be wrong by a factor of four.
- When the server will not state a size - no Content-Length, or the URL is an HLS or DASH playlist - the line shows the bytes received and the speed, with no total and no percentage driven by a guess. The bar runs indeterminate.

## 1.1.17 — 2026-12-11

- The estimated total for a clip no longer drifts: when the source reports no size it is worked out once, after ten seconds of transfer, and then held for the rest of that download. The bar and the percentage run against that fixed number.
- One bounded correction is allowed if the frozen number is clearly wrong - more has arrived than it predicted, or ten seconds later the measured rate disagrees with it by half - and then it stays put.
- Sources that report a size are unchanged: a whole-video download measures against the stream's own size, and a clip against that size scaled by the section's share.

## 1.1.16 — 2026-12-11

- The "Listen while cutting" switch now has a line under it saying what it does: sound only, no picture. That is the truth for any link - the preview fetches the audio track of the video, so it works on a video too, it just plays no picture.
- A clip download shows its size while it downloads, measured against an estimate for that section. When the source reports no size at all, the estimate comes from the transfer itself: the measured rate times the section's length, smoothed over a few seconds so it settles instead of jumping, and only shown once the rate means something. Until then the line shows bytes and speed.

## 1.1.15 — 2026-12-11

- A section or clip download now shows a total to measure against: the size received against an estimate for that section, for example "Downloading… 14.5 MB of ~28 MB • 325 KB/s".
- The estimate is the whole stream's reported size scaled by the section's share of the video's length, and it is marked with a tilde because the bitrate is not perfectly even. The bar and the percentage are driven by the same estimate.
- When the source reports no file size at all, the line stays on the bytes received plus the speed and no total is invented.
- A whole-video download shows the same line against the stream's own reported size.

## 1.1.14 — 2026-12-11

- The progress line now carries a number: a percentage and speed when the engine reports them, and the bytes received plus the speed when it does not. The same text goes to the notification and to the app's own line, on the same throttle as the bar.
- Long clip ranges no longer appear to hang. Forcing a keyframe at the cut re-encodes the whole section at about real time, which is fine for a short clip and a twenty minute wait for a long one; ranges longer than two minutes are now copied instead, so they finish at network speed. Short clips keep the exact cut.
- While a transfer is running the bytes landing on disk are counted every 0.7 seconds, so the screen shows real movement even when the engine says nothing useful.
- The two watch buttons became one: "Play the selection".

## 1.1.13 — 2026-12-11

- The player now receives the part you selected, from your start mark to your end mark, with two seconds of padding on each side so a mark at the very edge is not clipped. A clip longer than ten seconds can therefore be cut in the player, which is the whole point of the range.
- A selection longer than two minutes is capped at two minutes, and the card says so and points at the part download, which is the right tool for a long range. Nothing is downloaded silently.
- The frame at each mark and the listen buttons are unchanged: they fetch their own short windows and are not affected by the cap.

## 1.1.12 — 2026-12-11

- Fixed a crash when opening a preview with another app: the file provider now covers the app's cache and private files as well as Downloads, so a preview section can be handed out safely.
- A preview section is checked before the player opens. If it cannot be read, it is rebuilt once through the system muxer to give it a fresh index, and only then opened. If it still cannot be read, the card says what failed instead of opening a player that will fail.
- The download bar now moves on sources where the engine hands the transfer to ffmpeg and reports progress as elapsed time rather than a percentage: the app turns that time into a real percentage using the video length it already knows.
- Cut always answers: the button is no longer silently disabled when the range is incomplete, and a tap now says "set the start first", "set the end first" or "the clip is too short".
- A cut of a preview section is saved into Downloads/Temo and appears in History, instead of being written into the cache where it would have been cleaned up.

## 1.1.11 — 2026-12-11

- Playback from a mark: two buttons under the range slider, one at the start mark and one at the end mark. Tapping one fetches ten seconds from that point (video and sound) and opens them in the player the app already has, from the beginning of that section.
- The section is fetched at the lowest quality that carries both a picture and sound, ten seconds at most, so it stays small instead of pulling the whole video.
- The "Frame at each mark" and "Preview" switches govern both: with them off there is no fetch of any kind.
- Download percentage is real now: the notification carries a determinate bar with "Downloading… 42%" beside it and moves with the download instead of sitting at zero.
- The speed and the time left appear next to the percentage, and the app's own progress line shows the same numbers.
- When the source reports no total size there is nothing to divide by, so the notification shows the bytes received and the speed, and the bar runs indeterminate instead of pretending to be a percentage.
- Updates are throttled to four a second at most, so the bar does not flicker.
- The same applies to a clip download, which goes through the same path.
- Quality: a media URL that ends with "mp4/" followed by a query string was skipped by the header reader, which is fixed. The header is also read in small chunks and stops as soon as the picture size is found, so it no longer pulls megabytes for one number.

## 1.1.10 — 2026-12-11

- The clip card has a "Frame at each mark" switch, on by default and remembered between launches.
- As soon as a start or end thumb is released, the app fetches the real picture at that point instead of the static thumbnail, so the start of the video can be seen.
- The fetch happens on release only, never while dragging, and after a short pause so it does not fire a burst of requests.
- The old picture stays on screen with a small spinner until the new one is ready, and the card is never blanked. A failed fetch shows a one-line note and keeps the old picture.
- Every frame is cached, so going back to a point already looked at is instant and offline.
- With the Preview switch off there is no request at all.
- The frame comes from a two second section at the lowest quality that has a picture, not from the whole video.

## 1.1.9 — 2026-12-11

- The quality shows even when the site does not report it in the format data: the app looks for the height in the format note, the format id, the file name inside the stream URL, and the video's own top-level data.
- If none of that has it, the app reads the start of the file itself (the MP4 header) and takes the exact width and height from it, so the number comes from the video rather than a guess.
- The "Best quality" row now carries the real number that was found, not a generic label.
- "Quality not reported by the source" only appears after all of those attempts, and a file that is not an MP4 (webm, for example) is left alone rather than guessed at.
- Only the first megabyte of the file is fetched, or its tail when the header sits at the end, and the whole attempt has a short time budget so a download never waits on it.

## 1.1.8 — 2026-12-11

- Listening before downloading is opt-in: a new switch in the clip card, off by default. While it is off there is no audio fetch and nothing waits. When it is on the two play buttons appear, and the first tap prepares the sound.
- The switch remembers its position between launches, like the Preview switch.
- Preparing the sound no longer depends on the source offering an audio-only stream. When it has none, the app takes the best stream that carries audio and cuts a short section around the mark, so only a source with no audio at all ends in the failure message.
- The range slider now opens on the whole video, so both thumbs sit at the ends and the numbers (0:00.0 and the full length) match where the thumbs are, and no numbers are left over from the previous link.
- A thin bar under the switch draws the chosen range against the whole video, so the range can be seen and not only read.
- Every row in the Quality card carries real numbers from the source: the height (1080p or 1080p60), the container, the size and the codec (h264/aac for example).
- The "Best quality" row says up to which height and the largest expected size instead of a generic label.
- Audio rows show the bitrate, the size and the codec.
- When the source reports no resolution at all the row says so instead of staying blank.
- Long rows ellipsize instead of breaking the card.

## 1.1.7 — 2026-12-11

- Clip times are in tenths (0:40.3) on both ends, not whole seconds only.
- Two buttons under the range slider: the first plays the first four seconds from the start mark so the beginning can be heard, the second plays the last two and a half seconds before the end mark so the end can be checked.
- The sound is downloaded once per link, and every later tap is instant and offline. Only the first tap takes a few seconds and shows a progress percentage.
- When the sound cannot be prepared, a clear message appears and the download itself keeps working.
- Downloads use the same tenths, so the clip is cut at exactly the point that was heard.

## 1.1.6 — 2026-12-11

- Cutting happens inside the player itself: play the file, stop where the wanted part begins, tap "From here", continue, tap "To here", then "Cut".
- A thin bar under the seek bar shows the chosen range with a mark at each end.
- The cut file is saved next to the original as "name-cut", and the original is left untouched.
- Cutting works offline and without re-encoding, so it takes seconds. Audio is cut on the frame (about 20 ms) and video starts at the nearest keyframe before it.
- When the file is in a format the system cannot write, a clear message appears and the "Open with another app" button stays available.

## 1.1.5 — 2026-12-11

- An in-app player for finished downloads: from History, tapping open plays the file inside the app instead of handing it to another app.
- Audio opens as an audio player, video plays with picture and sound.
- A real seek bar that can be dragged, a play/pause button, and the current time and full length.
- Works offline, because the file is already on the phone.
- The "Open with another app" button stays at the top of the player in case a particular format does not play in it.
- When the file has been deleted or moved, the player says so clearly instead of hanging.

## 1.1.4 — 2026-12-11

- The app icon is blue: the icon background and the block inside it use the app's own blue, and the drawing inside is white so it stays legible when small.
- The icon is one symbol: the download mark (arrow down) interlocked with the music mark (note head, stem and flag) instead of the two sitting side by side.
- PNG icons for older Android versions (square and round) at every size, so the icon looks right on every device.

## 1.1.3 — 2026-12-11

- The "Update download engine" button moved off the main screen and into the drawer. The automatic background update is unchanged.
- The engine card on the main screen appears only while preparing or after an error, and stays hidden in the normal case.
- Drawer order: Language, About, Contact the developer, Update download engine, Check for updates (last).

## 1.1.2 — 2026-12-11

- The video preview also appears inside the "Download part of the video" card, above the range slider: thumbnail, title, channel and length, so the video is in view while the range is picked.
- The same Preview switch governs both previews together.

## 1.1.1 — 2026-12-11

- Fixed a crash on launch: the automatic engine update was touching the UI from another thread, which closed the app a moment after the screen appeared.
- An error screen: any unexpected error is written to a file inside the app, and a screen with the details and a "Copy the report" button appears instead of the app closing silently.

## 1.1.0 — 2026-12-11

- New colours: the blue identity on a dark background across every screen.
- English is the default language, with eleven more, and the choice is remembered after the app is closed.
- A drawer with the language choice and About.
- A range slider to pick part of a video before downloading.
- Fixed downloads of very short videos.
- Fixed re-downloading the same video at another quality: the new file is saved next to the old one as "Title (2)".
- Fixed the GitHub Actions workflow (build-apk.yml) so the build succeeds without the old setup-android step.
- "Contact the developer" in the drawer: a dialog with an explanation, a button that opens the repository's issues page on GitHub, the version number, and handling for a device with no browser.
- The engine card keeps only the "Update download engine" button, and the status text appears only while preparing or after an error.
- The engine updates in the background on every launch without any interruption, and there is also a manual button in the drawer.
- "Check for updates" in the drawer: the app reads version.json from the repository and, when a newer version exists, shows its number, the notes and a download button that opens the link in the browser.
- About dialog: the licence line was removed, the description no longer mentions the licence, and a "Created by TeMoGiN" line was added under the version number.
- A video preview card after "Get qualities": thumbnail, title, channel name and length.
- A "Preview" switch inside the preview card to show or hide it, remembered between launches.

**Licence:** the project stays on GPL-3.0 and the LICENSE file is unchanged. The only edit was to the text shown in the About dialog.
