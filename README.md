# x-search

Website (`x-search.html`, `server.js`) + Android app (`android/`).

## Get the app (no Android Studio needed)
1. Put everything in this zip into your GitHub repo, keeping the `android/` and `.github/` folders.
2. GitHub > **Actions** > **Build Android app** > **Run workflow**.
3. When it finishes, open the run and download **x-search-apk**, unzip it, install `app-debug.apk`
   (allow "install unknown apps" for your browser/files app when asked).

Or open the `android/` folder in Android Studio and press Run.

The app loads `https://x-search-lfjm.onrender.com`. To point it elsewhere, change `siteUrl` in `android/app/build.gradle.kts`.

## Keys (on Render)
`GOOGLE_API_KEY` (+ optional `GOOGLE_CX`) or `BRAVE_API_KEY` turn on live results, videos, images and news.
