# x-search on GitHub only (no Render, no server)

From v3.3 the app needs no server at all. The screens live inside the APK, search / news / suggestions / AI / summaries run on
the phone, and team cards, league tables and stock quotes run inside the page using the phone's internet.
GitHub builds the APK for you.

## 1. Make the repo
1. GitHub > **New repository** > name it (for example `x-search`) > choose **Private** (the signing key is inside `android/app/`) > Create.
2. Upload everything from this zip, keeping the folders **`android/`**, **`web/`**, **`docs/`**, **`tools/`** and the hidden **`.github/`** folder.
   If your phone/computer hides `.github` while uploading: GitHub > **Add file > Create new file**, type the name
   `.github/workflows/build.yml`, paste the contents of `build.yml` from this zip and commit.

## 2. Add your Google key (optional but recommended)
Repo > **Settings > Secrets and variables > Actions > New repository secret**:
- `GOOGLE_API_KEY` = your API key
- `GOOGLE_CX` = your Search engine ID
See `docs/GOOGLE-KEY.md` to lock the key to the app. The build prints the SHA-1 you need (Actions > the run > "Signing fingerprint").

## 3. Build
**Actions > Build Android app > Run workflow**. When it is green, open **Releases** and download **x-search.apk**.
It installs over your current x-search and keeps your bookmarks, notes and settings, because the signing key and the app's
internal address (`siteUrl` in `android/app/build.gradle.kts`) are unchanged. **Do not change `siteUrl`**: it is only a private name
the app uses for its own pages; changing it would hide your saved data.

## 4. Delete the Render site
Once the new APK is installed and works, delete the Render service. Nothing in the app calls it any more.

## What changed for you
- Edit the website part in `web/x-search.html` (the build copies it into the app). Push to `main` and GitHub builds a new APK.
- Backups: **Settings > Account**. "Save backup to a file", "Email backup to myself", "Copy backup" work on every phone with no account.
  Google Drive backup works on phones with Google Play services. Email *accounts* need a server and are off (they only show if you
  build with `-PserverUrl=...`).
- The old Node server is gone from this repo; older zips (v3.0 to v3.2) still have it if you ever want it.
