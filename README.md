# Maino WiFi Terminal

Native Android terminal-themed Wi-Fi monitoring and connectivity assistance for the HONOR GFY-LX2 (Android 14).

**Application ID:** `za.co.wifipilot.ai`  
**Version:** 0.3.0-alpha  
**Build status:** CI build and emulator smoke tests are required before an APK is published.

## Smart Link Guard

- Tracks Wi-Fi networks independently so that a delayed `onLost` callback for an old network cannot incorrectly mark a newer Wi-Fi connection as disconnected.
- When Smart Mobile Data is enabled, validated Wi-Fi immediately applies the mobile-data OFF policy.
- A 15-second grace interval suppresses mobile-data toggling during brief Wi-Fi loss or validation interruptions.
- When Smart Mobile Data is enabled and validated Wi-Fi does not return before the grace interval expires, the mobile-data ON policy is applied.
- A recovery during the grace interval cancels the pending fallback.
- The grace interval is a software debounce only. It does not fake RF signal, preserve association to an unreachable access point, or force Android to reconnect.

## Network selection and Android platform limits

Android 10+ deprecated/blocked legacy app-controlled connection methods for ordinary apps targeting modern SDKs. Wi-Fi suggestions can provide candidate networks to Android, but the platform ultimately chooses whether and when to connect. Suggestions are not a way to seize control of the user's existing saved-network list. Maino therefore does not force-disconnect a working network or claim it can override Android's roaming logic.

A stronger-network switch can only be responsibly automated when Maino has an authorised candidate network configuration and Android accepts the suggestion. For ordinary networks already saved by the user, Android's Wi-Fi framework remains the connection-selection authority. Repeated Wi-Fi scans are avoided. Passive connection telemetry is sampled every minute, while history is stored at five-minute intervals to limit battery use.

## Smart Data Guard

- Uses ConnectivityManager callbacks rather than continuous Wi-Fi scans.
- Smart Mobile Data is controlled by one user-facing ON/OFF automation toggle; OFF leaves the current mobile-data setting untouched.
- When enabled, Shizuku is bound only for the automatic policy. The policy turns mobile data off on validated Wi-Fi and requests it on after 15 seconds without validated Wi-Fi.
- Separately observes Wi-Fi and the active default route.
- Classifies Wi-Fi as disconnected, connected without validated internet, captive portal, or internet-validated.
- Uses Shizuku UserService only while Smart Mobile Data is enabled and after the user separately starts Shizuku and grants permission.
- The app reports whether the system setting read-back matched; actual per-SIM mobile-data state still requires physical-device verification.

## Adaptive Recovery Engine

- Classifies the current Wi-Fi state into a conservative next-step recommendation: captive-portal sign-in, checking Wi-Fi settings, improving access-point proximity, or checking the router/upstream connection.
- Uses recent local validation history to escalate repeated failures and marks six or more consecutive failed samples as critical.
- Applies a one-minute anti-repeat cooldown in its deterministic decision model.
- Publishes the recommendation, severity, failure streak and cooldown state in the Live Link Intelligence panel.
- Advisory only: it does not force disconnects, toggle Wi-Fi, launch captive-portal UI, or perform disruptive recovery actions. Android retains control of network association and selection.
- The failure streak is based on stored five-minute history samples; it is not a real-time packet-loss counter.

## Current implementation

- User-started foreground monitoring service.
- Concurrent tracking of multiple Wi-Fi Network objects.
- Privacy-safe local Wi-Fi history: up to 288 samples (about 24 hours of continuous monitoring at five-minute intervals), tracking RSSI and validation state without storing SSID, BSSID, IP address or portal text.
- Link-health score combines signal quality (65%) and validated internet availability (35%); trend is calculated from older versus recent samples and is marked insufficient until four samples exist.
- Fifteen-second link grace/debounce state machine.
- Validated Wi-Fi immediately cancels the fallback timer.
- Persistent monitoring notification and Android Internet controls shortcut.
- Shizuku-based mobile-data command attempt.
- Accessibility-based captive-portal detection and user-approved gesture recording/replay.
- Multi-pointer touch capture and replay (subject to Android's maximum simultaneous-stroke limit).
- Gesture replay waits for Android's completion callback, retries failed/cancelled dispatches with bounded backoff, and times out missing callbacks instead of racing ahead.
- Workflow capacity increased from 12 to 60 ordered actions; older saved workflows remain readable.
- HTML-aware captive-portal form analysis using JSoup, informed by Apache-2.0 WiFiAfterConnect form/handler patterns. It identifies login and terms forms without reading field values or submitting credentials.
- HTTPS Wi-Fi-bound 204 probe with the required INTERNET permission; the app does not enable global cleartext traffic.
- Adaptive launcher icon for the Android home screen.
- Floating recorder overlay with drag handle, elapsed timer, captured-action counter, pause/resume, minimise/expand and Stop & Save controls. The overlay is provided by the enabled Accessibility Service and remains available while the user navigates Android screens.
- A transparent pass-through capture layer records one-finger taps, long presses and sampled swipe paths, then forwards each gesture to the portal with Android's Accessibility gesture API. The floating controls stay above the capture layer.
- Checkable controls are enriched with their exposed checked state and selector where Android provides it, allowing replay to avoid toggling a checkbox that is already in the desired state.
- A portal workflow is bound to the current Wi-Fi SSID; it will not replay against a different SSID.
- Recording stores safe control selectors and labels where exposed, normalized gesture paths, action duration and time between actions. The app's Captive Portal Recorder menu starts a session and opens the floating panel; the panel can be moved out of the way while the portal is completed. It does not store typed values, passwords, cookies, or page contents. Touches on editable/password fields and separate keyboard windows are excluded.
- Replay is opt-in and only runs when the matching captive-portal UI is visible to the enabled Accessibility Service.
- Replay stops if a recorded control cannot be matched uniquely and safely; it waits for Android's Wi-Fi validation before declaring the login complete.
- A successful validated Wi-Fi session resets the replay guard so a later portal expiry can trigger the workflow again.

## Tests

- JVM unit tests cover transient loss, recovery inside the grace period, expiry, repeated unvalidated events, immediate validated-Wi-Fi recovery, and rejection of stale queued mobile-data commands after network transitions.
- CI runs an Android 15 emulator smoke test that launches the app and exercises the portal recorder against native simulator controls, including a swipe gesture.
- Emulator tests do not prove HONOR-specific background survival, real radio roaming, Shizuku permissions, or carrier data toggling. Those require the physical HONOR GFY-LX2.

## Known limitations

- Cannot keep a radio associated with an access point that is physically out of range.
- Cannot force Android to connect to an arbitrary saved SSID on Android 14.
- Cannot guarantee stronger-network roaming; Android controls saved-network selection.
- Android owns captive-portal presentation. Maino cannot guarantee launching another app's portal screen invisibly from the background; Android 10+ background-activity restrictions apply. If the system does not present the portal UI, the user must open the Android Internet panel / sign-in notification.
- Accessibility replay is visible-UI automation, not hidden browser control. It requires the user to enable Maino's Accessibility Service and explicitly enable auto replay.
- Multi-touch replay is bounded by Android's accessibility gesture stroke/duration limits. Some portals may ignore synthetic pinch/zoom or multi-pointer actions; physical-device verification is still required.
- The HTML form analyzer currently identifies form structure only. It does not automatically enter credentials or submit login forms; the existing visible-UI recorder/replay remains the safe login workflow. Coordinates are normalized to the display and may need re-recording if the portal layout or orientation changes substantially.
- The recorded workflow is stored locally in app-private preferences. It contains selectors and timing only; no credentials are stored or replayed. Networks requiring username/password entry are not supported by this click-only recorder.
- Portal matching is heuristic and depends on accessible text and stable button selectors. Some captive portals may not expose controls to Accessibility or may change their layout.
- A successful replay is not assumed to mean success: Android's validated-Wi-Fi capability is the completion signal. Physical testing against the work portal and the HONOR GFY-LX2 is still required.
- HONOR battery-management behaviour and mobile-data control remain to be validated on the actual handset.

## Build

The GitHub Actions workflow runs unit tests, an Android emulator smoke test, then builds and uploads the debug APK. Download it from the successful workflow run's Artifacts section.

## Open-source integrations

See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and `third_party/licenses/` for source attributions and license texts. Compatible MIT and Apache-2.0 patterns have been adapted; GPL-3.0 code was reviewed but not copied without a project licensing decision.
