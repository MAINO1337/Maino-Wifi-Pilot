# Maino WiFi Pilot

Native Android Wi-Fi monitoring and captive-portal assistance for the HONOR GFY-LX2 (Android 14).

**Application ID:** `za.co.wifipilot.ai`  
**Current version:** 0.1.0-alpha  
**Status:** Initial source import and CI bootstrap; not yet device-validated.

## Current implementation
- User-started foreground monitoring service.
- Event-driven default-network observation (available, lost, validated internet, captive portal).
- Persistent low-importance notification with current network state.
- Shortcuts to Android Wi-Fi and Accessibility settings.
- Accessibility-based captive-portal text detection only; no automatic clicking or credential submission.

## Android platform constraints
Android 10+ restricts ordinary apps from enabling/disabling Wi-Fi programmatically and from taking over saved-network association. Android itself handles saved-network reconnection. A third-party app cannot connect to an AP the radio no longer detects. Background scans are throttled, so this project uses network callbacks rather than continuous polling.

Portal replay is deliberately not enabled. Safe automation requires a user-approved portal/domain profile, encrypted credential storage, robust field identification, and explicit testing before any credentials are submitted.

## Build
The GitHub Actions workflow in `.github/workflows/android.yml` builds a debug APK on pushes and pull requests. Download the APK from the workflow run's Artifacts section after a successful build.

Local build requires JDK 17, Android SDK Platform 35 and Build Tools, and Gradle 8.9:
```bash
gradle --no-daemon assembleDebug
```

## Device setup
1. Install the debug APK.
2. Grant notification permission when requested.
3. Start monitoring in the app.
4. If testing portal detection, enable Maino WiFi Pilot under Android Accessibility settings.
5. On HONOR devices, review App launch / battery settings if Android stops the foreground service.

## Roadmap
1. Build and manifest validation in CI.
2. HONOR Android 14 installation and background endurance testing.
3. User-controlled network recovery assistance within public Android APIs.
4. Portal profile recording, domain allow-list, and Keystore-backed encrypted secrets.
5. Accessibility replay with user-approved scope and safe verification.
6. Battery comparison against Automate under identical conditions.

No claim of automatic reconnection, portal replay, or battery savings should be made until the corresponding feature is implemented and measured.
