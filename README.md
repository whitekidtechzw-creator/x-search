<div align="center">

<img src="https://capsule-render.vercel.app/api?type=waving&height=210&color=0:050816,45:1536A8,100:8B5CF6&text=x-search&fontColor=FFFFFF&fontSize=62&fontAlignY=38&desc=Search%20Beyond%20Limits%20%E2%9C%A6%20AI%20%E2%80%A2%20Web%20%E2%80%A2%20Browser&descAlignY=60&descSize=16" width="100%" alt="x-search banner"/>

### ⚡ A smarter search experience. A powerful AI companion. A browser in your pocket.

<p>
  <a href="https://x-search-lfjm.onrender.com/"><img src="https://img.shields.io/badge/🚀_LAUNCH_x--search-LIVE-7C3AED?style=for-the-badge&labelColor=080B16" alt="Launch x-search"></a>
  <img src="https://img.shields.io/badge/Platform-Web%20%7C%20Android-2563EB?style=for-the-badge&labelColor=080B16" alt="Platforms">
  <img src="https://img.shields.io/badge/AI-Powered-06B6D4?style=for-the-badge&labelColor=080B16" alt="AI powered">
</p>

<p><b>Developed by Whitekid Techzw × Sancho Tech</b></p>

<a href="https://x-search-lfjm.onrender.com/">🌐 Open the live application</a>

</div>

---

## ✨ About x-search

**x-search** is a feature-packed search platform designed to bring web discovery, AI assistance, sports information, useful tools and browser features into one experience.

Search the web, explore images and videos, catch up with news, ask AI questions, follow football teams, create AI images and browse websites — all from one clean interface.

The project includes a responsive web application and a dedicated Android app with native browser capabilities.

---

## 🌌 Features

### 🔎 Smart Search
- Search the web, images, news and videos.
- Search suggestions and quick search shortcuts.
- Search filters for recent content.
- Search result caching to reduce repeated API requests.
- Site ranking controls: block unwanted domains or promote preferred sites.
- Quick bangs such as `!yt`, `!w` and `!gh`.

### 🤖 x-AI — Your AI Assistant
- AI chat with selectable models and modes.
- AI Overview cards for question-style searches.
- Ask different models and compare their responses.
- AI Council: compare answers from multiple AI engines and view a consensus.
- Summarise public web pages into key points.
- Continue conversations and ask follow-up questions.
- Read AI answers aloud in the Android app.
- Optional custom OpenAI-compatible API configuration.

Available model and task modes include ChatGPT, Gemini, Claude, DeepSeek, Grok, LLaMA, Mistral, Qwen, Copilot, Blackbox, coding, maths, explaining, writing, summarising, translation and more. Availability depends on the configured providers.

### 📱 Android Browser
- Full-screen Android app experience.
- Multiple tabs with a tab overview.
- Back, forward, home and refresh controls.
- Desktop-site mode and find-in-page.
- Bookmarks, browsing history and downloads.
- Open links inside x-search or in an external browser.
- Full-screen video support.
- Print pages or save them as PDF.
- Built-in ad and tracker blocking.
- Share text or links into x-search.
- Native voice search and Android text-to-speech.
- Long-press a link to open, copy, share or download it; long-press an image to save it.
- Copy the page link and clear history, cookies and cache from the menu.

### 📥 Download Manager & APK Installer (Android)
- Downloads run inside x-search and keep going in the background, with a progress notification.
- A strip above the navigation bar shows the app being downloaded, the **MB downloaded**, speed and time left, with **Pause** and **Continue** buttons.
- The **Downloads** screen lists every download with the app's name and icon, a progress bar, **Pause / Continue**, **Cancel** and, when finished, an **Install** button.
- Downloads resume from where they stopped, even after the connection drops or the app is closed.
- Finished APKs show the real app name, icon and version read from the file. Already-installed apps show **Open**, newer versions show **Update**.
- Safety checks: the downloaded file is verified to be a real APK, and web pages posing as APK links are rejected.
- File details with SHA-256, share a file, copy the download link, save a copy to the phone's Downloads folder, or paste any link to download it.
- Optional: delete the installer automatically after the app is installed.

### ⚽ Football & Sports
- Search supported football teams.
- Team overview, fixtures, results and league tables.
- Squad information and team-following shortcuts.
- Match details, scorers and selected match events.
- Followed teams can appear on the home page.

*Sports coverage is based on the available public ESPN feed and may not always reflect live updates.*

### 🎨 AI Image Creation
- Generate images from text prompts.
- Create multiple image results.
- Save generated images to your device.

### 🧰 Extra Tools & Answer Cards
- Knowledge panels for people, places and things.
- Translation shortcuts.
- Graphs and mathematical plots.
- Maps powered by OpenStreetMap.
- Weather, currency and other information cards.
- Definitions, country information and cryptocurrency prices.
- Stopwatch, colour picker and moon phase.
- Links to research and discovery services, including Scholar, Shopping, Flights, Trends, Lens, Wolfram Alpha, arXiv and PubMed.

### 🇿🇼 Zimbabwe & World News
- Zimbabwe news from configured RSS sources.
- World news discovery.
- News cards with available images.
- Cached news feeds to reduce repeated requests.

### 🔐 Personalisation & Privacy
- No account is required for the core search experience.
- Bookmarks, history, notes and site rules are stored on the device.
- Backup and restore for supported personal data.
- Settings to control features such as Online AI, AI Overview and daily wallpaper.
- Server-side request limits and caching help protect API quotas.

**Privacy note:** When Online AI is enabled, prompts may be sent to configured or public third-party AI providers. Those providers may process or retain submitted content under their own policies. Disable Online AI in settings if you do not want to use those online services. Offline x-AI utilities do not require an internet connection.

---

## 🚀 Try x-search

<div align="center">

<a href="https://x-search-lfjm.onrender.com/">
  <img src="https://img.shields.io/badge/OPEN_x--search_NOW-Launch%20Application-8B5CF6?style=for-the-badge&logo=googlechrome&logoColor=white&labelColor=080B16" alt="Open x-search">
</a>

**Live website:** https://x-search-lfjm.onrender.com/

</div>

---

## 🛠️ Technology

| Component | Technology |
|---|---|
| Web interface | HTML, CSS and JavaScript |
| Backend | Node.js and Express |
| Android application | Kotlin |
| Android browser | Android WebView |
| Android downloads | Resumable HTTP downloads (range requests) with a foreground service |
| Android build | Gradle |
| Football data | ESPN public feeds |
| Search providers | Google Programmable Search or Brave Search |
| AI integrations | Configurable AI providers and model endpoints |
| Maps | OpenStreetMap |
| News | RSS feeds |

---

## ⚙️ Run Locally

### Requirements
- Node.js 18 or newer
- npm
- An internet connection
- Search provider API credentials for live search results

### 1. Clone the repository

```bash
git clone YOUR_REPOSITORY_URL
cd x-search
```

### 2. Install dependencies

```bash
npm install
```

### 3. Configure environment variables

Create a `.env` file only if your deployment setup loads it, or set the variables in your terminal/hosting dashboard.

```env
PORT=3000

# Choose Google Programmable Search or Brave Search
GOOGLE_API_KEY=your_google_api_key
GOOGLE_CX=your_google_search_engine_id
BRAVE_API_KEY=your_brave_api_key

# Optional OpenAI-compatible AI provider
AI_API_KEY=your_ai_api_key
AI_BASE_URL=https://your-provider.example/v1
AI_MODEL=your_model_name

# Optional AI request limit per visitor per hour
AI_RATE_PER_HOUR=40
```

Use either `GOOGLE_API_KEY` or `BRAVE_API_KEY` to enable live search. Google is used when its key is configured; Brave is the fallback when no Google key is set. `GOOGLE_CX` is optional if the server's configured default search engine ID is suitable.

Keep API keys private. Never commit real credentials to a public repository.

### 4. Start the server

```bash
npm start
```

Open:

```text
http://localhost:3000
```

---

## ☁️ Deployment on Render

1. Push the project files to a GitHub repository.
2. Open Render and create a **New Web Service**.
3. Connect your repository.
4. Set the runtime to **Node**.
5. Set the build command:

   ```bash
   npm install
   ```

6. Set the start command:

   ```bash
   npm start
   ```

7. Add the required environment variables in Render's **Environment** settings.
8. Deploy the service.

The live x-search deployment is:

**https://x-search-lfjm.onrender.com/**

---

## 📦 Build the Android APK

You can build the Android release through GitHub Actions without installing Android Studio locally.

1. Push the project, including the `android/` and `.github/workflows/` folders, to GitHub.
2. Open your repository's **Actions** tab.
3. Select **Build Android app**.
4. Press **Run workflow**.
5. Wait for the workflow to finish.
6. Open the repository's **Releases** page and download `x-search.apk`.
7. Install the APK on your Android device. Android may ask you to allow installation from your browser or file manager.

You can also open the `android/` folder in Android Studio and run the app from there.

The Android app is configured to load the current x-search website. If you deploy your own copy, update the `SITE_URL` configuration in `android/app/build.gradle.kts` before building.

---

## 🔑 Search & AI Configuration

| Variable | Purpose |
|---|---|
| `GOOGLE_API_KEY` | Enables Google Programmable Search |
| `GOOGLE_CX` | Google Programmable Search Engine ID |
| `BRAVE_API_KEY` | Enables Brave Search fallback |
| `AI_API_KEY` | Optional key for an OpenAI-compatible AI service |
| `AI_BASE_URL` | Base URL for the AI provider |
| `AI_MODEL` | Model name used by the configured provider |
| `AI_RATE_PER_HOUR` | Per-visitor hourly AI request limit |
| `PORT` | Port used by the Node.js server |

Additional optional integrations are supported by the project code. Configure their credentials in your hosting environment when needed.

---

## 🤝 Credits

| Contributor | Contribution |
|---|---|
| **Whitekid Techzw** | Developer / project creator |
| **Sancho Tech** | Development collaboration |

Built with a combination of open technologies and external services. Names and services mentioned in this README belong to their respective owners.

---

## 💡 Project Vision

x-search is built around one idea:

> **One search. More answers. More possibilities.**

The goal is to keep improving the experience with smarter discovery, useful AI tools, a capable Android browser and features that make everyday browsing easier.

---

<div align="center">

<img src="https://capsule-render.vercel.app/api?type=rect&height=2&color=0:06B6D4,50:8B5CF6,100:EC4899" width="100%" alt="gradient divider"/>

### ⚡ x-search — Search Beyond Limits

**Created by Whitekid Techzw × Sancho Tech**

<a href="https://x-search-lfjm.onrender.com/">VISIT x-search</a>

<sub>Made with passion, code and ambition. ✦</sub>

</div>
