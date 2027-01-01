# User guide

[Back to the README](../README.md)

## Get started

1. Install the signed APK from [GitHub Releases](https://github.com/Today20092/voice-input/releases/latest). Android 8.0 or newer and an ARM64 device are required.
2. Open the app's settings, grant microphone permission, and follow the voice-input setup.
3. This branch includes **ASR4ALL Medium** for English dictation without a model download. Open **Speech model** to download another recognizer, including Orukeet or legacy Whisper. Saved choices are preserved; an existing selection of the formerly bundled English-39 model now needs its optional download.
4. Start dictating. Live text depends on the model; the final result is delivered after recording stops.

The stable app uses `org.futo.voiceinput.moonshine`, a separate package from upstream FUTO Voice Input. Stable 1.4.7 updates this fork's earlier releases and tested betas while retaining settings, recordings and downloaded models. Existing model selections are preserved.

We recommend **Advanced → Model comparison** to find a model that suits
your device. Record or import two or three typical passages, check the words
spoken, and compare speed, word error rate and sampled app RAM. Then test your
preferred model in ordinary dictation. See the [comparison guide](model-comparison.md).

Harper English cleanup is optional and off by default. Turn off **Basic text cleanup** in the cleanup settings to bypass it; existing beta preferences are preserved. It applies only to English text and requires no model download. See the [Harper removal guide](harper-removal.md) for removing its code and native dependency from a future release.

### App updates and Obtainium

<p align="center">
  <a href="https://github.com/Today20092/voice-input/releases/latest"><img alt="Download APK from GitHub" src="https://img.shields.io/badge/GitHub-Download%20APK-B5DFE8?style=for-the-badge&amp;logo=github&amp;logoColor=B5DFE8&amp;labelColor=29626B"></a>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22org.futo.voiceinput.moonshine%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FToday20092%2Fvoice-input%22%2C%22author%22%3A%22Today20092%22%2C%22name%22%3A%22FUTO%20Voice%20Input%20Moonshine%22%7D"><img alt="Add this app to Obtainium" src="https://img.shields.io/badge/Obtainium-Add%20app-C4A7E7?style=for-the-badge&amp;labelColor=493267"></a>
</p>

In builds containing the GitHub updater, **Check for updates** in settings checks this fork's latest stable GitHub release and reports whether an update is available. The update link opens the signed APK in your browser; Android asks you to approve installation. Failed checks do not mean the app is up to date. Beta releases are excluded. Older APKs must be updated manually once to receive this updater.

For update notifications and downloads, [add this app to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22org.futo.voiceinput.moonshine%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FToday20092%2Fvoice-input%22%2C%22author%22%3A%22Today20092%22%2C%22name%22%3A%22FUTO%20Voice%20Input%20Moonshine%22%7D) or tap the badge above. The link opens Obtainium with this fork's app configuration; review and confirm the import. If Obtainium is not installed, the redirect page offers an installation link. This follows [Obtainium's documented deep-link format](https://wiki.obtainium.imranr.dev/deep_links/).

To add it manually, use `https://github.com/Today20092/voice-input` as the app source. Leave prereleases disabled for stable updates. The repository publishes one signed ARM64 APK per release, so no APK filter is needed. See [Obtainium's source documentation](https://wiki.obtainium.imranr.dev/sources/).

This app is not listed in F-Droid's main repository. Its [inclusion policy](https://f-droid.org/docs/Inclusion_Policy/) requires free-software licensing; this project's [FUTO Source First license](../LICENSE.md) restricts commercial use. A separate F-Droid-compatible repository would need its own hosting, signing, and index maintenance. GitHub Releases and Obtainium are the supported download paths for now.

## Keyboard setup

For Android's voice input method, enable Voice Input Moonshine in Android's
input-method settings and select it using the system keyboard picker when
available. Under **Help & feedback**, **The wrong voice input opens** takes you to
those settings. Names and picker placement vary by device.

FUTO Keyboard's built-in recognizer and this separately installed app are
different choices. Installing this fork does not automatically select it
inside FUTO Keyboard. The app still hides the dedicated provider setup entry
until an upstream release supports it. Follow
[issue #16](https://github.com/Today20092/voice-input/issues/16) for restoration
and compatibility work.

If your keyboard exposes external or system voice input, choose this app there
or in Android's app chooser, then test a short dictation and cancellation.
Available controls depend on the keyboard version. Phone/editor dictation,
Bluetooth routing and spoken TalkBack coverage remain incomplete.

Upstream's [help change](https://github.com/futo-org/voice-input/commit/a15c965)
reports text loss with Microsoft SwiftKey. That report has not been reproduced
in this fork.

## Recording

Under **Recording**:

- **When should it stop?** ends a recording after 1, 2 or 3 seconds of silence, or
  only when you tap. The choice applies to every model.
- **Use Bluetooth microphone** (off by default) switches to a connected Bluetooth
  microphone when recording starts. Switching microphones in the recording
  window also updates this setting, once the new microphone is active. If
  Bluetooth is missing, refused, slow to connect or disconnects, recording
  continues on Android's default microphone and the setting is unchanged.
- **Pause music and videos** (on by default) asks other apps to pause playback while
  you record. Each app decides how to respond. Using a Bluetooth microphone can
  interrupt or degrade playback even when this is off.

With the Whisper/GGML recognizer and more than one language enabled, the app asks
which language you will speak before each recording. Turn off **Enable manual
language selection** on the **Languages** screen to detect it automatically. A
choice you saved earlier is kept. Other recognizers show this question only if
you saved that option as on.

## Personal dictionary and cleanup

Use **My words** for predictable corrections, such as `heard phrase => preferred phrase`. Bulk paste and UTF-8 imports up to 1 MiB let you preview additions, skip duplicates, and fix invalid mappings. These are text corrections; they do not train Orukeet or supply it with recognition hints. The optional [Arabic transliteration example](examples/arabic-transliteration.txt) is an editable starting point, not enabled automatically.

Enable **S1-mini by Superwhisper** under **Clean up text** for local English rewriting after Stop. It is off by default. Choose style, structure, context, and how long to keep the model warm. If cleanup times out or fails, the app keeps the raw transcript. Final dictionary corrections run after cleanup.

**Faster rewrite (experimental)**, under **Rewrite preferences**, shortens cleanup of longer dictations. It works on the CPU and on OpenCL. On the CPU, keeping it ready uses an estimated 235 MB more memory. GPU memory use hasn't been measured. Its results can differ slightly from the normal rewrite and may sometimes change the meaning. It is off by default.

Known non-English input bypasses cleanup. For recognizers that cannot report a language, enabled cleanup assumes English; turn it off for non-English dictation on those paths.

Opening cleanup settings runs a CPU benchmark when the installed model needs optimization. **Advanced → Rerun optimization test** also tests experimental OpenCL. Auto uses the fastest CPU result, because OpenCL starts slowly. To use the GPU, set **Advanced → Run S1-mini on** to **OpenCL**. Its first start can take longer than the cleanup time limit, and the app then keeps the raw transcript. Runtime controls and content-free S1 diagnostics are available in settings.

## Audio history and recovery

Open **History** to find recordings by transcript preview, view and copy full text, or retranscribe with the current model, language, dictionary, and cleanup settings. Keep the history screen open while retranscription runs.

Each recording has direct Copy, Transcribe again and delete (bin icon) controls. **Show full transcript** appears when the preview is cut off; Copy always copies the complete saved transcript.

Recording backups are on by default with 24-hour retention, adjustable from 1 to 720 hours under **Delete them after**. The app asks before a shorter time deletes recordings you already have. Saved audio includes canceled and failed attempts so it can be recovered. Storage failures show a warning without blocking ordinary dictation. Audio uses about 1.9 MB per minute in private storage excluded from Android backup.

To test models on your real dictations, use **Add from Audio history** in [Model comparison](model-comparison.md).

Delete individual entries or confirm **Clear history** to remove inactive recordings and transcripts. Active recordings and retranscriptions are protected. Turning backups off stops new saves; shortening retention removes older entries. Uninstalling the app or clearing its data removes recordings.

Expiry is checked during app use and by a periodic Android job. Android may delay background deletion while the app or device is stopped.

## Popup and recording UI

The recognition UI shows the selected model and a scrolling waveform driven directly by microphone amplitude. Under **Advanced**, enable **Unobtrusive recognizer popup (beta)** to move the speech-recognition activity near the bottom and remove background dimming. It does not change the voice keyboard layout or recognition engine.

The voice keyboard uses a compact bar waveform beside finish and cancel controls.
It hides provisional text while recording. The separate recognition activity
keeps its larger layout and transcript preview. Prompts scroll when space is short.

<img src="screenshots/v1.4.7/recording-panel.png" alt="Compact recording panel with an audio-driven waveform and finish/cancel controls" width="540">

This Android emulator UI fixture illustrates the panel, not an actual dictation.

### Clean up text layout

Open **Clean up text** for separate **Basic text cleanup** and **AI rewrite**
cards. Basic cleanup uses Harper for English spacing, capitalization, article
choice and dot runs without a model download. AI rewrite uses optional S1-mini and can change wording.
When both are on, AI rewrite runs first, then Basic text cleanup, and personal
vocabulary corrections run last.
The before/after example and expandable explanations show what each option does.
For ASR4ALL, built-in PCEC already formats text, so S1-mini is skipped while its
preference is preserved for other models. Basic cleanup remains independent.

<img src="screenshots/v1.4.7/cleanup-basic.png" alt="Basic text cleanup with an example and English-language confirmation" width="280">
<img src="screenshots/v1.4.7/cleanup-rewrite.png" alt="AI rewrite download and preferences" width="280">

Captured from the release interface in the Android emulator.

## Diagnostics and privacy

Open **Help & feedback → Report a problem → Export bug report**, add optional notes, review the summary, and share the ZIP yourself. For intermittent issues, enable detailed mode before reproducing the problem; it stops automatically after 30 minutes.

Standard diagnostics stay local and are on by default, with an off switch and a Clear action. They cover recording, model loading, recognition, cleanup, delivery, downloads, managed failures, and available Android process-exit reasons. Retained standard evidence, including prepared reports, is bounded to seven days and 10 MB.

Standard reports exclude audio, dictated text, personal vocabulary, clipboard or surrounding text, receiving-app names, raw Logcat, URLs, and exception messages. Notes you type into a report are included as entered. Transcript-inclusive exports are separate and require explicit consent. Nothing uploads automatically.

Crash evidence is best effort, and delivery records cannot prove how another app displayed the text. Diagnostics recording and sharing still need a device smoke test. See [the diagnostics guide](diagnostics.md) for archive contents, retention details, and verification.

For model measurements on your phone, use [Model comparison](model-comparison.md).
The [phone dictation test](phone-performance-test.md) also covers ordinary
microphone dictation, cold/warm trials and diagnostic export.

An [initial S25 Ultra diagnostic baseline](research/phone-diagnostics-baseline-2026-09-25.md) contains 27 completed Orukeet dictations on 1.4.3. The median wait from Stop to result-ready was **0.85 seconds**, ranging from **0.59 to 2.32 seconds** for recordings of 2.88 to 47.88 seconds. These are ordinary-use observations, with no controlled cold/warm split or accuracy assessment.
