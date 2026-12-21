# Sign in with Google: Firebase setup for Nana (app.Nana)

Sign-in is optional. Without this setup Nana builds and runs as a guest-only app: Settings > Profile says
"Google sign-in isn't set up in this build" and nothing pretends to sign in. Music, likes and playlists never depend on it.

## 1. Create or choose a Firebase project you own
1. Open <https://console.firebase.google.com>, create a project (Analytics can stay **off**; Nana adds none).
2. Add an **Android app** with package name **`app.Nana`** (capital N; nickname `Nana`). If a previous package was registered, keep it and use **Add app → Android** in the same project. Firebase package names are case sensitive.

## 2. Register the signing certificates actually used
Add both fingerprints for every key you install with (Project settings > Your apps > app.Nana > Add fingerprint).
The local key in `signing/debug.keystore` (the same local key as the previous builds):

| | Fingerprint |
|---|---|
| SHA-1 | `45:D8:51:5F:9B:08:60:FF:EF:6D:88:B7:2D:17:9B:E2:33:4E:9C:6C` |
| SHA-256 | `7E:51:64:B9:D1:DB:82:99:9A:AF:BE:CE:A0:26:81:90:16:83:8D:06:B6:64:D8:69:93:DA:80:F9:71:A6:54:C3` |

Check them yourself: `keytool -list -v -keystore signing/debug.keystore -storepass android`.
A future Play release key (and Play App Signing's key) needs its own SHA-1/SHA-256 added the same way.

## 3. Enable Google as a sign-in provider
Authentication > Sign-in method > **Google** > Enable, choose a support email, save. This creates the **Web client**
OAuth ID that Credential Manager uses as the server client ID (it ends up in `google-services.json` as
a Web OAuth client, type 3; the Google Services plugin generates `default_web_client_id`). Nana requests no other scopes.

## 4. Put google-services.json in place (locally, never in Git)
Download `google-services.json` (Project settings > app.Nana) and save it as **`app/google-services.json`**.
It is ignored by Git (`.gitignore`) and excluded from source ZIPs. The Google Services Gradle plugin is applied only when
that file exists, then generates `default_web_client_id`.

## 5. Build and verify
```
./gradlew assembleRelease
```
Install, open Settings > Profile (or tap the Home avatar) and tap **Sign in with Google**. The account chooser should
appear; after choosing, Profile shows the account name, email and photo. Sign out and Switch account clear Credential
Manager's state as well. If the chooser shows "developer error"/no accounts, the SHA fingerprints or the package name
don't match the key you installed with.

## What Nana does and doesn't do
- Uses Credential Manager (`GetSignInWithGoogleOption`) + Firebase Authentication. No legacy GoogleSignInClient, no WebView.
- Stores no tokens itself (Firebase keeps the session). Profile choices are keyed by Firebase UID, never the email, in
  no-backup storage. Personal photos stay on the phone; nothing is uploaded.
- Adds network access only for sign-in and the optional Google profile photo. No analytics, ads, sync or music uploads.

## Build verification (0.9.2 and later)

Use the same case-sensitive Android registration, certificate and project for both the Android and Web OAuth clients. If you downloaded the file before enabling the provider, download it again. Do not hardcode a client ID in app code. Keep the local Google Services file out of Git, source archives and logs.

For a configured project, `./gradlew :app:processReleaseGoogleServices` must generate a nonempty `default_web_client_id`. The resource must survive release shrinking. A successful build cannot prove a live sign-in. With an internet connection and an Android device that has Google Play services, test the account chooser, successful sign-in, return to Profile after relaunch, and sign-out. A guest build stays available without network access.
