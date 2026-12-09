# Provider-aware captive portal detection

## Scope

Maino WiFi Pilot now has a clean-room, detection-only provider fingerprint layer. It classifies selected portal platforms from URL and HTML markers and feeds a provider match into the existing portal page classifier.

Current fingerprints:
- UniFi guest session paths and hotspot markers
- Aruba Cloud Guest host, login path, capture query, and page configuration marker
- Cisco web-auth URL markers
- Fortinet/FortiGate authentication path markers
- WiFiDog / CoovaChilli page markers

A provider match is evidence that a page resembles a known portal implementation. It is **not** proof that a login is possible, that a form can safely be submitted, or that internet access has been restored. Android's validated network capability remains the source of truth for connectivity.

## Safety boundaries

- No form values are read.
- No credentials are stored or submitted.
- No JavaScript is executed.
- No portal authentication is attempted by this fingerprint layer.
- HTML input is bounded before inspection.
- Unknown and ambiguous providers remain unmatched.

The existing gesture recorder remains the fallback for user-authorised portal interaction. The provider detector is deliberately separate from gesture replay and Wi-Fi radio recovery.

## Upstream research and licensing

Research reference: https://github.com/binarynoise/CaptivePortalAutoLogin

That project demonstrates a provider-adapter approach and documents many portal integrations. At the time of this implementation, GitHub's repository metadata reports no declared licence and no licence file is present in the inspected repository tree. Therefore, no upstream source files or implementation code were copied into Maino WiFi Pilot. The code in this repository is an independent implementation of URL/HTML fingerprint matching.

Before any direct source-code reuse, obtain explicit permission or a clear licence from the upstream maintainer. Re-check the upstream licence before future integrations.
