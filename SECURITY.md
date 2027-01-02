# Security Policy

## Supported Versions

| Version | Status |
|---|---|
| 2.8.x | Actively maintained |
| 2.7.x | Critical security fixes only |
| 2.6.x and earlier | End of life — no further updates |

---

## Privacy Architecture

Void Player is designed to operate entirely without internet connectivity:

- All audio parsing, playback, metadata extraction, and AI categorization runs on the user's device.
- No telemetry, crash reporters, analytics SDKs, or advertising networks are included.
- No user account or authentication is required.
- User data (playlists, favorites, folder history, EQ settings) is stored in local app-private storage (Android SQLite + `SharedPreferences`, Windows `%LocalAppData%\VoidPlayer`, Linux XDG data/config directories) and is never transmitted.

---

## Reporting a Vulnerability

If you discover a security vulnerability or privacy issue in Void Player, please report it responsibly before any public disclosure.

### Step 1: Do not disclose publicly first

Do not open a public GitHub issue for security vulnerabilities. Public disclosure before a patch is available may expose users to risk.

### Step 2: Submit a private security advisory

Open a private advisory through GitHub's Security Advisories feature:

[Submit a Security Advisory](https://github.com/TUSHAR91316/Void-Player/security/advisories/new)

### Step 3: Include the following details

- A clear description of the vulnerability.
- Numbered steps or a proof-of-concept to reproduce the issue.
- The affected platform or platforms (Android, Windows Desktop, or both).
- The potential impact if the vulnerability were exploited.
- A suggested remediation, if one is known.

---

## Response Timeline

| Action | Target |
|---|---|
| Initial acknowledgment | Within 48 hours of receipt |
| Severity assessment and triage | Within 5 business days |
| Patch release for critical severity | Within 14 days |
| Patch release for moderate severity | Within 30 days |
| Public disclosure | After the patch is released and distributed |

---

## Scope

The following are within scope for this security policy:

- APK or binary integrity issues.
- Unauthorized filesystem access or path traversal vulnerabilities.
- Memory safety issues in native audio components (DSP, effects processing).
- Android media session controller validation and foreground service security issues (`PlaybackService`).
- Issues that allow one app to access another app's private storage.

The following are outside scope:

- Vulnerabilities in upstream third-party libraries. Please report those to the respective project.
- Issues that require physical access to an unlocked device.
- UI or usability issues that have no security impact.
- Denial-of-service issues that affect only the reporting user's own device.

---

## Listen Together Pairing & Transport Security (v2.8)

- **Key Agreement**: Ephemeral ECDH P-256 (`secp256r1`) with HMAC-SHA256 commitment and 6-digit numeric comparison (`(SHA-256(pkL || pkH || nL || nH) as u32) mod 1_000_000`).
- **Session Encryption**: HKDF-SHA256 derives separate directional AES-256-GCM keys (`kHL`, `kLH`) with strictly monotonic 64-bit frame counters and replay rejection, plus `kClock` for truncated HMAC-SHA256 UDP clock packets.
- **Hardening**: Host binds TCP/UDP (`47100–47199`) only during an active session, caps concurrent connections at 8, enforces a 15 s unauthenticated timeout, bans repeated auth failures per IP for 10 minutes, and serves chunks strictly by active `trackId` (no filesystem paths).
