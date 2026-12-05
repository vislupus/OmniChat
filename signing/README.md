# signing/ — OmniChat's portable signing identity

**This folder is private.** After the first build it contains the permanent release key and its
password. Anyone with a copy can publish updates that your phone accepts as OmniChat.

## What is in here

| File | Private? | Purpose |
|---|---|---|
| `bootstrap.ps1` | no | Creates/validates keys. Run automatically by `build-release.bat`. |
| `signing-state.json` | no | App ID, policy and state (`unused` → `ready`) and the release fingerprint. |
| `release.p12` | **yes** | Release keystore (PKCS12, RSA 3072, valid ~33 years). Created on the first build. |
| `release.properties` | **yes** | Keystore password, alias, type. Path is relative (`storeFile=release.p12`). |
| `release-cert.der` / `release-cert.sha256` | no | Public certificate and its SHA-256 fingerprint. |
| `debug.p12` / `debug.properties` | yes (dev only) | Project-local debug key, so the global `~/.android` keystore is never used. |
| `.pending/`, `.lock` | — | Temporary, only while a build runs. |

Nothing outside this folder is needed to keep signing OmniChat. `build-config.json` keeps a
redundant *public* copy of the fingerprint to detect a lost or swapped folder — it contains no secret.

## Backup (do this once after the first successful build)

1. Copy the **entire** `signing` folder somewhere outside the project — ideally an encrypted
   container or an encrypted USB stick that you control.
2. Keep at least two copies in different places. A copy inside the project folder alone does
   not protect against disk loss.

If the release key is lost, you can never ship an update to the installed app: Android would
require uninstalling OmniChat (which deletes its chats) to install a build signed with a new key.

## Restore / move to another computer

1. Put the project (source) on the other computer.
2. Copy your backed-up `signing` folder over the project's `signing` folder (whole folder).
3. Double-click `build-release.bat`.

No paths, passwords or settings have to be edited: everything is relative to this folder, and
the build re-detects the JDK and Android SDK. The build verifies that the folder belongs to
`com.vislupus.omnichat` and that the key matches the recorded fingerprint.

## What the build refuses to do

* Create a new release key when the app already has an identity (missing/corrupt files → it stops
  and asks you to restore the folder).
* Use a signing folder from another app or with a different fingerprint.
* Fall back to debug signing for a release, or print/commit any password.

Only reviewed project files should ever be executed. If you restore this folder from an
untrusted place, inspect `bootstrap.ps1` first.
