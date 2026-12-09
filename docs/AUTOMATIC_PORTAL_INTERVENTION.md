# Automatic captive-portal intervention

## User-visible behaviour

Automatic portal intervention is enabled by default and can be disabled from the Captive Portal Automation card.

It is independent of saved workflows and gesture replay. When the monitored Wi-Fi network transitions into Android's captive-portal state, or the Wi-Fi-bound HTTP probe detects a redirect/intercept, Maino:

1. Records a pending portal intervention.
2. Attempts to open a plain-HTTP trigger URL (`http://neverssl.com/`) so the network can redirect the browser to its sign-in page.
3. Posts a high-importance notification with an explicit **OPEN WI-FI SIGN-IN** action as the fallback.
4. Clears the intervention notification when Android reports validated internet again.

While Wi-Fi remains unvalidated, a Wi-Fi-bound portal probe is retried every 20 seconds. This detection retry is independent of the optional Wi-Fi stabiliser keep-alive feature. It stops when the Wi-Fi network is validated, becomes a captive portal, or disconnects.

The network monitor is a foreground service. Enabling automatic intervention requests notification permission where Android requires it and starts the monitor. The setting survives process restart through the existing runtime preferences and monitor restore path.

## Android background-launch limitation

Android 10 and later restrict starting activities from the background. Maino makes a best-effort direct launch attempt when a portal transition is detected, but Android or an OEM battery/background policy may prevent it. The high-importance notification is therefore the reliable intervention path: tapping **OPEN WI-FI SIGN-IN** opens Maino's portal-intervention screen. That screen temporarily binds Maino's process to the exact affected Wi-Fi `Network`, then loads an HTTP trigger page in a WebView so cellular fallback cannot steal the request. The original process network binding is restored when the screen closes.

A generic third-party app cannot guarantee an unsolicited full-screen browser takeover on every Android version/OEM without relying on restricted full-screen intent categories or user-granted special access. Maino does not misuse call/alarm full-screen notification privileges.

## Scope and safeguards

- Works without any recorded workflow or enabled gesture replay.
- Does not submit credentials, accept terms, or click portal controls automatically.
- Only triggers on captive-portal detection, not every transient Wi-Fi drop.
- Uses a cooldown and pending-state guard to avoid repeated browser launches/alerts.
- Clears the alert after validated internet returns.
- The monitor must remain enabled. HONOR background execution and automatic launch behaviour require physical-device validation.
