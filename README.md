# Maino WiFi Pilot

Native Android Wi-Fi monitoring and captive-portal assistance for the HONOR GFY-LX2 (Android 14).

**Application ID:** `za.co.wifipilot.ai`  
**Current version:** 0.2.0-alpha  
**Status:** Smart connectivity policy and event-driven monitoring implemented; build and physical-device validation pending.

## Smart Stay Alive and Smart Data Guard

- Observes Wi-Fi independently from Android's default internet route. This allows it to detect Wi-Fi loss even after Android has selected cellular data.
- Uses ConnectivityManager callbacks rather than continuous Wi-Fi scans.
- Classifies Wi-Fi as disconnected, connected without validated internet, captive portal, or internet-validated.
- Applies a clear data policy: validated Wi-Fi means mobile data should be off; disconnected, captive, or unvalidated Wi-Fi means mobile data should be available.
- Provides an Internet controls shortcut from the persistent monitoring notification.
- Does not blacklist a saved network because its signal is weak.

### Android limitations — important

On Android 10+ an ordinary third-party app cannot reliably force the Wi-Fi radio to remain associated when the access point is no longer detectable, force a saved-network connection, or toggle mobile data. Those are system/privileged controls. The app therefore monitors and recommends the correct state; it does not falsely claim to toggle mobile data automatically. Android's own Wi-Fi framework decides roaming, association, and weak-signal disconnect behavior.

A signal below the radio's usable threshold cannot be held by software. The app can avoid interfering with the connection, detect a loss, and allow Android's saved-network recovery to operate. It cannot manufacture RF coverage.

Foreground monitoring is user-started and remains subject to Android 14 foreground-service rules and HONOR battery-management policies. Users may need to allow background activity in HONOR settings.

## Current implementation
- User-started foreground monitoring service.
- Separate default-route and Wi-Fi network callbacks.
- Wi-Fi state classification and SmartConnectivityPolicy.
- Persistent low-importance notification with data-policy guidance and Internet controls shortcut.
- Accessibility-based captive-portal text detection only; no automatic clicking or credential submission.

## Not yet implemented / verified
- Forced Wi-Fi reconnection (not available to ordinary apps on modern Android).
- Automatic mobile-data toggling (system/privileged API required).
- Portal recording/replay and encrypted credential storage.
- Device endurance, weak-signal and battery testing on the HONOR GFY-LX2.
- Signed release APK.

## Build
The GitHub Actions workflow builds a debug APK on pushes and pull requests. Download the APK from the workflow run's Artifacts section after a successful build.

Local build requires JDK 17, Android SDK Platform 35 and Build Tools, and Gradle 8.9:
```bash
gradle --no-daemon assembleDebug
```

## Device setup
1. Install the debug APK.
2. Grant notification permission when requested.
3. Start monitoring in the app.
4. Use the persistent notification's Internet controls action to inspect or change Android connectivity settings.
5. If testing portal detection, enable Maino WiFi Pilot under Android Accessibility settings.
6. On HONOR devices, review App launch / battery settings if Android stops the foreground service.

No claim of automatic reconnection, mobile-data toggling, portal replay, or battery savings should be made until the corresponding feature is implemented and measured.
