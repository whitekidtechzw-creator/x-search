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
