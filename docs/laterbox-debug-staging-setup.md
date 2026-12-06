# Laterbox Debug — Staging Backend & Firebase Provisioning Guide

Laterbox Debug (`com.laterbox.app.debug`) is configured to **fail closed** when Staging is not yet provisioned:
- Default Staging URL placeholder: `https://staging-api.laterbox.xyz/`
- When unconfigured or unreachable, the app displays **`STAGING — NOT CONFIGURED`** and blocks backend-dependent requests rather than silently falling back to Production (`https://api.laterbox.xyz/`).
- In-app updates for Laterbox Debug always query `Adetisola/Laterbox-Dist-Staging` directly via GitHub Releases (`debug-manifest.json`), so updates work even before a Staging backend is deployed.

## 1. Dedicated Internal Signing Certificate

- Package ID: `com.laterbox.app.debug`
- Signing Certificate SHA-256:
  `68:63:56:87:51:E2:0E:EA:D8:57:6F:69:2B:0B:89:10:26:58:1E:F7:FA:59:AC:58:8A:11:2F:01:3B:13:67:56`
- GitHub Actions Secrets on `Adetisola/Laterbox-Android`:
  - `INTERNAL_KEYSTORE_BASE64`
  - `INTERNAL_KEYSTORE_PASSWORD`
  - `INTERNAL_KEY_ALIAS`
  - `INTERNAL_KEY_PASSWORD`

## 2. Firebase Console Setup (for `com.laterbox.app.debug`)

1. Open the Firebase Console project for Laterbox.
2. Under **Project Settings → Your apps → Android (`com.laterbox.app.debug`)**, add the SHA-256 fingerprint above:
   `68:63:56:87:51:E2:0E:EA:D8:57:6F:69:2B:0B:89:10:26:58:1E:F7:FA:59:AC:58:8A:11:2F:01:3B:13:67:56`
3. If using a separate Firebase Staging project in the future, download its `google-services.json` and place it at `app/src/internal/google-services.json`.

## 3. GitHub App Permissions (`DISTRIBUTION_APP_ID`)

Ensure the GitHub App (`DISTRIBUTION_APP_ID`) used by `.github/workflows/internal-debug-release.yml` is installed on **`Adetisola/Laterbox-Dist-Staging`** with **Contents: Read & Write** permission.

## 4. Provisioning a Live Staging Backend (Vercel + Firestore)

1. Deploy `Adetisola/Laterbox-API` to a dedicated Vercel Staging environment/domain (e.g. `staging-api.laterbox.xyz`) or Preview branch.
2. Point it to an isolated Staging Firestore database / Firebase project (`FIREBASE_SERVICE_ACCOUNT_JSON` / `GOOGLE_APPLICATION_CREDENTIALS`).
3. Set `LATERBOX_ALLOW_INTERNAL_ANALYTICS=true` on the **Staging** deployment only (never on Production), so internal test analytics & notification telemetry are recorded in Staging Firestore while Production continues to ignore `X-Laterbox-Channel: internal` / `com.laterbox.app.debug`.
4. Verify `GET https://staging-api.laterbox.xyz/health` returns `200 OK`.
5. In Laterbox Debug → **Developer Tools → Backend Environment**, tap **Save & Probe /health** (or use a custom Staging URL). Once `/health` returns `2xx`, the persistent indicator transitions from `STAGING — NOT CONFIGURED` to `STAGING`.
