# x-search

Website (`web/x-search.html`) + Android app (`android/`). **v3.3+: no server. See docs/NEW-REPO.md.**

## Get the app (no Android Studio needed)
1. Put everything in this zip into your GitHub repo, keeping the `android/` and `.github/` folders.
2. GitHub > **Actions** > **Build Android app** > **Run workflow**.
3. When it finishes, open the repo's **Releases** page and download **x-search.apk** (a signed release build),
   then install it (allow "install unknown apps" for your browser/files app when asked).
   If an older debug version is installed, uninstall it first: the signing key is different.

Links to your site open in the app, and so do links inside it. Long-press a link for open / browser / copy / share.
(v3.3: there is no server any more, so Android cannot verify site links; the app still opens its own pages.)

## x-AI (offline assistant)
Menu > **x-AI assistant**, or type `@ai your question` in the search box. It runs on the phone with no API and no internet:
maths, unit conversion, dates and time zones, notes and tasks ("remind me to ..."), search across your own notes/bookmarks/history,
text tools (summarize, word count, base64), number tools, dice/coin/pick, passwords, and shortcuts like "images of lions".
It is rule-based, not a large language model. Math and unit answers also appear as a card on the search page.
Settings > **Backup & restore** copies/restores your notes, tasks, bookmarks and history.

## Google-style extras
- **Knowledge panel** (Wikipedia summary, photo and link) for people, places and things.
- **Translate** in the search box: `translate good morning to french`, `thank you in shona`.
- **Graphs**: `graph x^2`, `plot sin(x) from -6 to 6`, `y = 2x + 1`.
- **Maps tab** shows an OpenStreetMap map (`map of harare`); the **More** tab links to Scholar, Shopping, Flights, Trends, Lens, Wolfram Alpha, arXiv, PubMed and more.
- **Stopwatch**, **colour picker** (`color picker`, `#ff8800`) and **moon phase**.
The panel, translate and map cards use free public services (Wikipedia, MyMemory, OpenStreetMap), so they need internet and can be rate-limited.

## AI inside the APK (v1.4)
The app now carries its own copy of the AI engine (`AiEngine.kt`), so answers still work when your Render server is asleep, busy or its AI route is down.
The website tries `/api/ai` first (15 s), then falls back to the engine inside the app. All commands, system prompts and the API list live in
`ai-models.json` (bundled in the APK under `android/app/src/main/assets/`). To add or remove an API or model, edit `tools/gen-ai-models.js`,
run `node tools/gen-ai-models.js`, and rebuild. The server also lists models at `GET /api/ai/models`.
Models/modes: Auto, AI, ChatGPT, Gemini, Claude, DeepSeek, Grok, LLaMA, Mistral, Qwen, Copilot, Blackbox, Code, Maths, Explain, Write, Summarise, Fix grammar, Translate, Recipe, Email, Poem, Story, Plan, Anime.
Read an answer aloud with the **Read aloud** button (uses the phone's text-to-speech, app only).

## AI Overview (beyond Google)
Question-style searches show an **AI Overview** card. Settings > **AI Overview (auto)** makes it answer automatically; otherwise it waits for your tap.
Unlike Google you see which engine answered, can **ask another model** (Gemini, ChatGPT, Claude, DeepSeek, Grok) with one tap to compare, copy, have it read aloud, or continue in chat.

## New in v3.0
- **Home-screen widget**: long-press the home screen, Widgets, x-search. A search bar with a microphone. Tap it to open the search page; tap the mic to speak (`SearchWidget.kt`, `res/layout/widget_search.xml`).
- **Quick Settings tile**: edit the tiles in the notification shade and drag in **x-search** (`XSearchTile.kt`).
- **App lock** (menu): asks for the phone's fingerprint, face, PIN or pattern after 30 seconds away. Needs a screen lock set in Android.
- **Picture-in-picture**: press Home while a video is full screen and it keeps playing in a small window.
- **HTTPS everywhere**: normal `http` links are upgraded to `https` (the app blocks plain http).
- `xsearch://search` opens the native search page (used by the widget and the tile). The V3 pieces from v2.36 to v2.38 are included: browser-style home and results, crash recovery, reopen closed tab, "Open with" list, default browser.

## New in v2.38: x-search is a browser in the "Open with" list
- Tap a link in WhatsApp, SMS, email... and x-search is now offered next to Browser, Bing and others (`http`/`https` intent filter in `AndroidManifest.xml`). Choose **Just once** or **Always**.
- A link from another app opens in a **new tab** (the page you were reading stays). Plain `http` links are upgraded to `https`.
- Saved `.html` pages from a file manager open in the app. "Search the web" requests from other apps (`WEB_SEARCH`) open results.
- Menu: **Set as default browser** opens Android's default-app settings.

## New in v2.37: faster and more stable
- **Crash recovery**: if Android kills a tab's web engine (low memory), only that tab restarts with a toast; before, the whole app closed (`onRenderProcessGone`).
- **Reopen closed tab** in the menu (last 10, memory only, cleared by Burn session).
- **Home opens instantly**: the last news list shows at once, even when old, and is refreshed in the background.
- **No internet banner** at the bottom; results and news reload by themselves when the connection returns.
- Images load lazily and decode off the main thread; errors cannot pile up silently (a toast after repeated errors).
- Website service worker (`sw.js`) opens from the cache and updates in the background (cache name `xs-v37`).
- Name clash fixed earlier: `setFullScreenMode` (Android's `Activity` already has `setImmersive`).

## New in v2.36: looks and works like the phone browser
- **Home** is the browser's: a 4-column shortcut grid (7 shortcuts + a blue **More**) and a plain news list with a small picture on the right. No second search box; the phone's address bar is the only one. AI Mode, Create images, Add shortcut and News topic moved into **More**.
- **Results** are flat white blocks separated by grey bands (favicon, site, address, blue title, snippet, three dots). Dark mode follows the phone. Desktop site keeps its own layout.
- **Apps**: two apps and a **More apps** button on the All tab. The button opens an Apps view (back arrow, **4.5 star and up** and **Editors' Choice** filters, long list). Tap an app for the store page or **Install** inside the app.
- **People also search for** is a list with a search button on each row.
- **Full screen** in the app menu hides the status and navigation bars (swipe from the top to peek). Videos still go full screen by themselves.
- Fixed: the page root also got the `.app` result-row style, which made the home page wider than the screen.
- `/api/apps` takes `n` (up to 30) in `server.js`/`extras.js` and in `LocalApi.kt`. Redeploy the server for the longer list online.

## New in v2.35: compact Apps card like the phone browser
- **Apps card** on the All tab: icon, name, rating and download count (248M), with a **More apps** button that opens the full install panel (Apps tab). Live data from `/api/apps`; falls back to the built-in app list.
- Web results now sit right under the Apps card instead of below two long install panels.
- **AI Mode** tab has a sparkle. Download counts show as 248M / 5K instead of 248,000k.

## New in v2.34: results that always load, AI that answers itself, Google-style tabs and desktop site
- **"Couldn't load results" fixed**: the phone engine (`LocalApi.kt`) and the server (`freesearch.js`) try DuckDuckGo (GET and POST), DuckDuckGo Lite, Bing and Mojeek at the same time and use the first that answers, with Wikipedia as a last resort. The page retries once too. **Rebuild the APK and redeploy `server.js` + `freesearch.js`.**
- **x-AI Overview starts by itself** on every search (new setting key `aiov2`).
- **Tab line like Google**: AI Mode, All, Images, Videos, Short videos, News, Forums, More and Tools, underline instead of pills.
- **Desktop site like Google's desktop**: left rail, wide search bar, flat results column (`html.desk`).

## New in v27: features browsers took years to build
- **Quick actions** (Chrome): type `clear history`, `dark mode`, `incognito`, `bookmarks`, `settings`, `data saver`, `translate page`... and an **Action** row appears in the suggestions.
- **Collections & Reading list** (Edge/Bing): on any result tap the three dots > **Read later** or **Save to collection**. Open them from the menu > Collections & reading list. Copy a list, remove items, make your own collections.
- **Advanced search** (Google): menu > Advanced search builds exact phrase, any of, none of, site, file type and date for you.
- **SafeSearch** and **Data saver** in Settings (SafeSearch is passed to Google/Brave/DuckDuckGo; Data saver hides thumbnails to save mobile data).
- **Stock card** (`stock apple`, `tsla stock`, `stock msft`) with a 30-day chart, from Stooq through `/api/stock`.
- **Public holidays** (`holidays zimbabwe`, `public holidays kenya 2027`) with a countdown.
- **TV show card** (`tv show breaking bad`, `series the office`) with rating, genres and the next episode.
**Redeploy `server.js` and `freesearch.js`** (stock route + SafeSearch).

## New in v26: one search line, YouTube videos, fixed screen
- **One search line**: the results page is now a single line (back, search bar, menu) with the tabs under it, like the phone browser. Tap the bar to open the full-screen search page with history and suggestions.
- **YouTube videos**: a "YouTube videos" strip in All and a full Videos tab, taken straight from YouTube (`freesearch.js`, no API key). Tap a video to play it inside the app; "Open on YouTube" is there if a video blocks embedding.
- **No more "Web results" link list**: if live results can't load you get a short message and **Try again**. The server falls back to DuckDuckGo for web/news and Wikimedia Commons for images when there is no Google/Brave key or the quota is used up. **Redeploy `server.js` and add `freesearch.js` to the repo.**
- **Fixed screen**: header stays pinned, no sideways drift or pull-bounce, no pinch-zoom inside the app, time filters scroll away instead of making the header tall, the video strip reserves its space so the page does not jump.

## New in v25: one theme everywhere + browser features
- **Theme**: Settings > Theme (Auto / Light / Dark) now drives the whole app. The site tells the app through `XSApp.setTheme`, and `AppTheme.kt` keeps the choice. The Downloads screen, tabs grid, download strip, find bar, top bar and dialogs all follow it (white and grey in light, charcoal in dark, Google blue accents).
- **Search page**: ↖ on a suggestion fills the box without searching, plus a Trending searches list under your history.
- **Lens** button in the search pill (opens Google Lens).
- **Result menu** (⋮): Share, Search this site, Open in new tab, Copy link, Summarize, Bookmark, Boost / Block site.
- **Discover-style topics** on the home feed: Zimbabwe, World, Sports, Tech, Business, Entertainment, Health, Science (`/api/feed?r=`; redeploy `server.js`).

## New in v24: phone-browser look
Home, search and results now follow a phone browser (like the Huawei browser):
- **Home**: top bar (home, search pill, menu), shortcut tiles (7 + **More**), AI Mode / Create chips, news feed with small and big-image cards.
- **Search page**: tap the bar on a phone and a full-screen page opens with a back arrow, your search history (CLEAR) and live suggestions. Phone back or the arrow closes it.
- **Results**: Google-style header (back, x-search, bookmark, avatar, menu), search pill with X and mic, tab strip, and result cards with site name, full URL, a three-dot menu and a blue title.

## New in v16 (app 1.7): a full browser app
Developed by **Whitekid Techzw x Sancho Tech**.
- **Bottom bar**: back, forward, home, tabs, menu. The phone's back button also goes back through your searches, closes find/fullscreen, then closes the tab.
- **Real tabs + tabs table**: links that ask for a new window open as a new tab; long-press a link > Open in new tab; tap the tab counter to see all tabs in a grid (tap to switch, ✕ to close, + New tab).
- **Menu**: new tab, find in page, desktop site, bookmark, bookmarks, history, downloads, summarize this page (AI), translate this page, share, open in browser, print / save as PDF, block ads & trackers (on by default, counts what it blocked), About.
- **Fullscreen video**, pull-to-refresh per tab, and downloads/installs as before.
- **AI answer in every search**: an AI Mode card sits at the top of results (on by default, Settings > AI answer in results). Ask follow-ups right there, switch model, ask the Council, or open full AI Mode with the conversation carried over. Single-word searches show an "Ask AI" button instead of auto-answering. In the app, when the server's hourly limit is reached the on-phone engine takes over.
- **Tables and formatting in AI answers** (markdown tables, lists, headings, bold, links).
- **← button** on the web page and browser/phone back now step through your searches.

## New in v15 (app 1.6)
- **Team cards like Google**: search `real madrid`, `arsenal`, `man utd`... for the team's standing, **Follow**, Overview / Matches / Table / Squad tabs, last result with scorers and red cards, next match and a highlights button. Followed teams appear on the home page. Data: ESPN's public feed (`sports.js`, no key, ~15 leagues, soccer only, can lag behind live play).
- **AI Mode** tab (first tab, like Google): just type, no commands. Keeps the conversation, pick Auto / Gemini / ChatGPT / Claude / DeepSeek / Grok / Council. Also on the home page.
- **Create** tab (like Bing Image Creator): describe a picture, get 4 AI images (free Pollinations generator), save them.
- **Install apps inside the app**: the Apps tab and app searches list apps from the Aptoide catalogue with an **Install** button. The APK downloads inside x-search (progress bar + notification) and then opens Android's installer. First time, Android asks you to allow installs from x-search. Any `.apk` link you tap in the in-app browser is handled the same way.
- **Links open inside the app**: a slim bar (✕, address, ⋮ menu with open in browser / copy / share) shows while you are on another site.
- **Bing-style extras**: Trending on the web (home page, from Wikipedia's most-read pages; Settings to switch off) and Daily wallpaper (Bing image of the day, Settings > Daily wallpaper, off by default).

## Features Google doesn't have
- **Site rules** (your own ranking): on any web result tap 🚫 to never see that site again, or ⬆ to always rank it first. Settings > **Site rules** lists and undoes them. Stored only on your device.
- **Summarize any page**: tap 📝 on a result, or search `summarize https://example.com/article`. The server reads the public page (`reader.js`, blocked from local/private addresses) and the AI gives bullet points. It uses the start of long pages, and says so.
- **AI Council**: search `council is intermittent fasting safe?` or tap **Ask the Council** under an AI Overview. Gemini, ChatGPT and DeepSeek answer side by side, then a consensus notes where they disagree. One question uses about 4 of your hourly AI requests (`AI_RATE_PER_HOUR`).
- **No tracking, no ads, no account**: searches and rules stay on your device; `!yt`, `!w`, `!gh` bangs jump straight to other sites.

## More answer cards (free, no keys)
`bitcoin` / `eth price` (CoinGecko), `country kenya` / `capital of japan` (REST Countries), `sunrise in harare`, `air quality in lusaka`, `earthquakes`, `my ip`.
These join weather, currency, definitions, translate, graphs, maps, knowledge panel, timers, colour picker and moon phase.

## Home page
- Shortcut tiles like the Huawei browser (Google, Gmail, Maps, YouTube, AppGallery, Huawei Cloud, Herald, NewsDay, ZimLive...). Long-press a tile to remove it, tap + to add your own. If you customised your tiles before, use Settings > Reset shortcuts to get the new set.
- News cards with photos: **Zimbabwe** (live RSS from MyZimbabwe, Financial Gazette, Herald, NewsDay, ZimLive, NewZimbabwe, Chronicle, ZimEye) or **World**. Cached for 15 minutes on the server. Edit `ZW_FEEDS` in `server.js` to add or remove sources.

## Online AI
Open questions in the x-AI chat (menu > x-AI assistant, or `@ai ...`) and the **Ask AI** button on question-style searches go to `POST /api/ai` (`ai.js`).
It tries your own key first, then free public engines (Pollinations, Grok, Gemini and others) until one gives a real answer.
Chat has a model/mode picker (ChatGPT, Gemini, Claude, DeepSeek, Grok, LLaMA, Mistral, Qwen, Code, Maths, Explain, Write, Summarise, Fix grammar, Translate, Recipe, Email, Poem, Story, Plan) and `/gemini ...`-style prefixes.

Set these in Render > Environment (all optional, but the first makes it far more reliable):
- `AI_API_KEY`, `AI_BASE_URL`, `AI_MODEL`: any OpenAI-compatible service, e.g. Groq (`https://api.groq.com/openai/v1`, `llama-3.1-8b-instant`), OpenRouter (`https://openrouter.ai/api/v1`) or Gemini (`https://generativelanguage.googleapis.com/v1beta/openai/`, `gemini-2.0-flash`).
- `AI_RATE_PER_HOUR`: questions per visitor per hour (default 40), so strangers can't burn your key.
- Extras, skipped when unset: `PAXSENIX_API_KEY` + `PAXSENIX_URL`, `GIFTED_TECH_API`, `NEXRAY_API`, `ELITE_API`, `KNIGHT_API_KEY`.

Privacy: without your own key, questions are sent to free third-party endpoints that can be slow, change or disappear, and may log what you send. Settings > **Online AI** switches it off. The offline x-AI skills (maths, units, notes...) never use it.

Or open the `android/` folder in Android Studio and press Run.

The app loads `https://x-search-lfjm.onrender.com`. To point it elsewhere, change `siteUrl` in `android/app/build.gradle.kts`.

## Keys (on Render)
`GOOGLE_API_KEY` (+ optional `GOOGLE_CX`) or `BRAVE_API_KEY` turn on live results, videos, images and news.

## New in v23 (app 2.1): Huawei-style bar, Google theme
- **Top bar** now matches the Huawei browser: home, address pill (lock + address, tap to type a URL or search), tab counter box, menu button. Back/forward/refresh/page info are in the menu's top row.
- **Menu** is a rounded popup with outline icons and switches (Private mode, Night mode, Desktop site, Block ads, Data saver). No emoji.
- The emoji row on the web page is gone (a single menu button remains on the website only). Theme uses Google colours (light and dark) and the phone's system font.
- New answer cards: `qr <text>`, `json {...}`, `sha256 <text>`, `uuid`, `epoch`, `url encode ...`, `base64 decode ...`, `days until 25 december`.
- **Tools hub** (search `tools`) and more cards: `bmi 70kg 175cm`, `tip 45 15% split 3`, `loan 5000 at 12% for 12 months`, `age 2000-05-14`, `15% of 240`, `roman 2026`, `bin 42`, `0xff`, `lorem 2`, `camel hello world` (upper, lower, title, snake, kebab, slug, reverse).

## Privacy and power tools (app 2.1, menu)
Features a browser tied to an ad business is unlikely to ship:
- **Clean tracking links**: strips utm_*, fbclid, gclid, msclkid, igshid and similar, and unwraps google.com/url redirects, when you open, copy or share a link.
- **Hide cookie banners** on other sites (common consent pop-ups), **Dark pages** (inverts any website, images kept normal).
- **Save page offline** / **Saved pages**: whole page kept on the phone as .mht, opens with no internet.
- **Burn session now** and **Burn on exit**: wipes history, cookies, cache and form data and closes other tabs. Notes, bookmarks and saved pages stay.
- **Search everywhere** card: `engines <query>` opens the same search on Google, Bing, DuckDuckGo, Brave, Startpage, Yandex, Ecosia, Yahoo.
- **Site settings** (menu): per website, always desktop, always dark, block JavaScript, own text size. Applied before the site loads.
- **Reader view**: strips a page to its article (large type, light and dark). Reload to leave it.
- **Read page aloud**: the phone's voice reads the article; choose it again to stop.
- **QR code for this page**: opens a QR of the cleaned link, ready to scan from another phone.

## Tools round 3 (web cards, type in the search box)
`calendar` / `calendar march 2027`, `world clock`, `time in tokyo`, `pomodoro`, `breathing`, `typing test`, `my device`, `wc <text>`, `morse sos`, `rot13 <text>`, `caesar 3 <text>`, `days between 2026-01-01 and 2026-12-25`, `weekday 2026-12-25`, `factor 360`, `prime 97`, `gcd 12 18`, `lcm 4 6`, `factorial 10`, `fib 50`, `invest 1000 at 8% for 10 years add 50`, `regex /\d+/ in room 42`. All are in the `tools` hub.
App menu: **Focus mode** blocks distracting sites (social, video) for 25 min to 4 hours.

## New in v28: Huawei-style search page + dark mode
- Tapping the address pill (or the site's search bar inside the app) opens a native full-screen search page: back arrow, outlined search bar with a search button, a "Search <text>" card (also offers what is on your clipboard), and a SEARCH HISTORY card with CLEAR. Magnifier icon for searches, globe for web addresses; tap to search, long-press to remove, ↖ fills the box.
- History is shared with the website's own list. The home page "Recent" now uses the same card style.
- Dark mode: the search page follows Light/Dark/Auto, the app repaints when the phone switches theme while open, and the saved theme is pushed into the site on every load.

## New in v29: one search bar, Chrome style
- In the app there is now only one search bar: the address bar at the top. The website's own bar and home button are hidden inside the app (the website in a normal browser is unchanged).
- Tapping the bar shows the current page's query or address, selected, so you can edit or replace it. On a normal web page you get **Copy link** and **Share** buttons.
- Voice search (mic) sits in the bar. While typing you also see matching bookmarks (star) and visited pages (globe) before your history and suggestions.

## New in v30: more from the search bar
- **Quick actions** under the empty search bar: New tab, Bookmarks, History, Downloads, Tabs.
- **Switch to tab**: type part of an open tab's title or address and tap to jump to it.
- **Calculator**: type `12*3`, `(5+2)^2`, `100/8` and the answer appears; tap to copy it.

## New in V2.30: launch polish
- **Clear (✕)** button in the search bar, like Chrome.
- **Ask x-AI**: for question-style text the first card also offers "Ask x-AI: ..." (sends it as `@ai ...`).

## Launch checklist
1. Run **Build Android app** on GitHub Actions and make sure it is green; install the APK on a real phone.
2. Test: open the bar, type, tap a suggestion, tap history, CLEAR, mic, back arrow, Light / Dark / Auto in Settings.
3. Redeploy `server.js` and `freesearch.js` on Render and open the site once so the server is awake.
4. Keep `xsearch-release.jks` private. If your GitHub repo is public, move the keystore and its passwords into GitHub Secrets, because anyone with the key can sign apps as you.

## New in V2.31: Aurora look, x-AI Overview, league tables, dark mode
- **Dark mode fixed at the root:** some phone WebViews never report "dark", so the page stayed light. The app now tells the page the real theme (`XSApp.effectiveTheme()`) before it paints, and again when the phone switches while the app is open. Auto still follows the phone; Light/Dark in Settings still win.
- **New look (Aurora):** violet-to-aqua accent, soft lavender pages, rounded cards, pill tabs. The Android bars use the same colours.
- **x-AI Overview:** the AI answer is now an overview card: short summary with the key facts highlighted, a table that folds behind "Show more", and "You can also check A, B and C" source links with a link chip that lists all sources. The AI is given the live search results first, so answers are current.
- **League tables:** "laliga table", "premier league standings", "psl log", "serie a", "bundesliga", "ligue 1", "mls" and more show a standings card (needs the new `/api/league` route in `server.js` and `sports.js`, so redeploy on Render).

## New in V2.32: Huawei-style menu, Settings and Permissions
- **Menu** now has exactly: back / forward / home / info / refresh, Add to..., Add to home screen, Find in page, Translate, Share, Bookmarks & history, Downloads, Toolbox >, Private mode, Night mode, Desktop site, Settings, Exit and the Whitekid Tech row. Everything else that used to be in the menu lives inside **Toolbox** (new tab, x-AI, summarize, reader view, read aloud, QR, copy link, print, save offline, focus mode, burn session ...).
- **Settings** is a full page with BASICS / ADVANCED / OTHER cards: name, search engine, appearance (Auto/Light/Dark), text size, page settings, notifications, SafeSearch, ad blocking, downloads, permissions, site settings, privacy, clear browsing data, online AI, AI Overview, restore defaults, about.
- **Permissions** page: one card per permission (location, microphone, notifications, install apps) with Allow / Allowed and a link to Android settings. It refreshes when you come back from Android settings.
- Settings that belong to the website are saved in the app and pushed into the site on every load, so they always stick.

## New in V2.33: optional Google sign-in + Drive backup (no Supabase)
- Settings > Account: **Sign in with Google**, **Back up now**, **Restore from Google Drive**, **Sign out**, **Delete my cloud data**.
- Guests can still use **Copy backup** / **Restore from clipboard** (no account, works on phones without Google Play services).
- Backup = notes, tasks, bookmarks, history, shortcuts, name, theme, engine, AI/home switches, plus the app's bookmarks, searches and privacy switches.
- Needs the one-time Google Cloud setup in `docs/GOOGLE-SIGNIN.md`. Until a client ID is pasted into strings.xml the feature stays off.

## 3.2 - Google Programmable Search first
`LocalApi.googleSearch()` (web / images / videos) runs before the server and the built-in engines. Key and engine id come from
`BuildConfig.GOOGLE_API_KEY` / `GOOGLE_CX` (env or -P at build time, see docs/GOOGLE-KEY.md). Quota / bad key makes it rest 1 h / 6 h.

## 3.3 - stands on its own (no server)
- Repo layout: `web/` (the screens, copied into the APK by Gradle), `android/`, `docs/`, `tools/`, `.github/workflows/build.yml`.
- `web/app-routes.js` + wrapped copies of `web/sports.js` and `web/freesearch.js` (made by the `wrapWeb` Gradle task) answer
  `/api/team`, `/api/league`, `/api/stock` inside the page. Their web requests go through `XSApp.httpGet` (only espn.com and stooq.com).
- `LocalApi.remote()` only calls a server when built with `-PserverUrl=` / env `SERVER_URL`; the address-bar suggestions use `LocalApi.suggestions()`.
- Backup without any server: **Save backup to a file** / **Restore from a file** (Android file picker), **Email backup to myself**.
