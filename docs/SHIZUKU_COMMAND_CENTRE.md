# Shizuku Command Centre

Maino's command centre uses the existing Shizuku UserService (shell UID 2000 or root UID 0) as its privileged execution bridge. It does not bundle a second Shizuku daemon or require a separately running terminal app. The bridge uses the same Shizuku service identity exposed to Rish.

## Console allowlist

- \`help\`
- \`wifi status\`
- \`wifi diagnostics\`
- \`wifi recover\` — controlled Wi-Fi radio disable/enable cycle with read-back verification.
- \`wifi scan\` — requests a scan and prints Android's scan results.
- \`network status\`
- \`system status\`

The parser accepts exact commands only. Shell operators, arbitrary paths, scripts, substitutions and unrecognised commands are rejected. Command output is bounded and each process has a timeout.

## Inject All Wi-Fi Workarounds

After explicit confirmation, the batch checks privilege UID and initial Wi-Fi state, runs the existing verified radio recovery sequence, requests a fresh scan, and captures final Wi-Fi and service diagnostics. It does not change saved network credentials, MAC randomization, proxy settings, VPN settings or mobile data.

A verified radio cycle is not proof that the access point has re-associated or internet has returned. Maino reports reassociation as pending and relies on its live network monitor to confirm \`INTERNET_OK\`. Android/OEM firmware can reject shell commands; such operations remain unconfirmed rather than being marked successful.

## Rish

Rish is Shizuku's shell interface. Maino uses its already-bound Shizuku UserService directly, avoiding an unnecessary external Rish process or bundled binary. Shizuku must be running and Maino's permission granted.
