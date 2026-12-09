# Third-party notices

## Quick Replay gesture recording approach

The pass-through gesture capture layer in `PortalGestureCaptureOverlay.kt` adapts the single-finger stroke sampling and tap / long-press / swipe classification approach from:

- Project: Quick Replay
- Repository: https://github.com/IAmHassasin/quick-replay
- Relevant upstream files: `android/app/src/main/java/dev/quickreplay/record/StrokeRecorder.kt` and `android/app/src/main/java/dev/quickreplay/overlay/CaptureLayer.kt`
- Copyright: Copyright (c) 2026 DevSamurai
- License: MIT License

Maino's overlay, portal-specific privacy filtering, workflow persistence, UI, and replay integration are separate adaptations. Quick Replay's original files are not bundled verbatim.

### MIT License

MIT License

Copyright (c) 2026 DevSamurai

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.


## Additional open-source references and dependencies

- **SpeedClicker** — MIT License, copyright SpeedClicker contributors. Maino's gesture playback sequencing, bounded retry/backoff and multi-pointer stroke handling are independently integrated using its published approach. Source: https://github.com/chadqian2012-sudo/SpeedClicker. License text: `third_party/licenses/MIT-SpeedClicker.txt`.
- **WiFiAfterConnect** — Apache License 2.0, copyright Sasha Vasko. Its generic portal form-inspection and provider-handler architecture informed Maino's Kotlin-native form analyzer. Source: https://github.com/sashavasko/WiFiAfterConnect. License text: `third_party/licenses/Apache-2.0-WiFiAfterConnect.txt`.
- **jsoup** — MIT License, copyright Jonathan Hedley. Used as the HTML parser dependency. Source: https://github.com/jhy/jsoup. License text: `third_party/licenses/MIT-jsoup.txt`.

## Reviewed but not copied

- **AutoClicky** is GPL-3.0. Its complete gesture engine was not copied into this project; doing so would introduce GPL distribution obligations that need an explicit project licensing decision. Source: https://github.com/notoriouzz/AutoClicky.
- **CaptivePortalAutoLogin** has no license file or SPDX license declaration in the repository metadata checked for this integration. Its source code was therefore not copied. Source: https://github.com/binarynoise/CaptivePortalAutoLogin.

The portal form analyzer identifies form metadata only. It deliberately does not read field values, store credentials, execute page scripts, or submit a form.
