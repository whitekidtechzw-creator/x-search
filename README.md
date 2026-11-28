# x-search

Website (`x-search.html`, `server.js`) + Android app (`android/`).

## Get the app (no Android Studio needed)
1. Put everything in this zip into your GitHub repo, keeping the `android/` and `.github/` folders.
2. GitHub > **Actions** > **Build Android app** > **Run workflow**.
3. When it finishes, open the repo's **Releases** page and download **x-search.apk** (a signed release build),
   then install it (allow "install unknown apps" for your browser/files app when asked).
   If an older debug version is installed, uninstall it first: the signing key is different.

Links to your site open in the app, and so do links inside it. Long-press a link for open / browser / copy / share.
Redeploy `server.js` on Render so `/.well-known/assetlinks.json` is live; that lets Android verify the app for your site's links.

## x-AI (offline assistant)
Menu > **x-AI assistant**, or type `@ai your question` in the search box. It runs on the phone with no API and no internet:
maths, unit conversion, dates and time zones, notes and tasks ("remind me to ..."), search across your own notes/bookmarks/history,
text tools (summarize, word count, base64), number tools, dice/coin/pick, passwords, and shortcuts like "images of lions".
It is rule-based, not a large language model. Math and unit answers also appear as a card on the search page.
Settings > **Backup & restore** copies/restores your notes, tasks, bookmarks and history.

Or open the `android/` folder in Android Studio and press Run.

The app loads `https://x-search-lfjm.onrender.com`. To point it elsewhere, change `siteUrl` in `android/app/build.gradle.kts`.

## Keys (on Render)
`GOOGLE_API_KEY` (+ optional `GOOGLE_CX`) or `BRAVE_API_KEY` turn on live results, videos, images and news.
