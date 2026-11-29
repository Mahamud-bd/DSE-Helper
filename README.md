# DSE Helper — Android project (GitHub Actions APK build)

This folder holds the Android project that turns the DSE Helper single HTML
file into an installable APK — built automatically on GitHub, no phone tool
needed.

## What's inside

- `app/src/main/assets/index.html` — the DSE Helper app (v2.0: force update,
  Live AB Bank section, Share button, new logo, smooth sidebar).
- `app/src/main/java/com/dse/helper/MainActivity.java` — a WebView wrapper:
  loads the HTML from assets, keeps accounts working (localStorage on),
  opens bank/Drive links in the phone's browser.
- `app/src/main/res/drawable/ic_launcher.xml` — the app icon (vector version
  of the DSE logo: navy rounded square with the rising chart arrow).
- `.github/workflows/build-apk.yml` — the GitHub Actions workflow.

## How the APK gets built

1. Push this folder to a GitHub repo (branch `main`).
2. GitHub Actions runs "Build DSE Helper APK" automatically.
3. When it finishes, open the run → **Artifacts** → download
   **DSE-Helper-v2.0.0** → the APK is inside.
   (Or run it manually: repo → Actions → Build DSE Helper APK → Run workflow.)

## Updating the app later

1. Replace `app/src/main/assets/index.html` with the new file.
2. In `app/build.gradle`, raise `versionCode` by 1 and set `versionName`
   (e.g. 201 / '2.0.1').
3. Push → a new APK is built.
4. Update the Drive version file (`dse-version.json`) to the new version and
   point its `downloadUrl` at the new APK, so old versions are forced to update.

## Important — read this

- **Package name is `com.dse.helper`.** It must never change once users
  install the app — changing it makes a different app.
- **This APK is signed with GitHub's debug key.** It installs as a *new* app,
  not as an update over the Hopweb APK (different signature). Existing
  Hopweb users must uninstall the old app first — and will lose their
  accounts/PINs stored in it. New users can install this APK directly.
- Force update still works: the app checks the version file on Google Drive
  at launch, exactly like the Hopweb build.
