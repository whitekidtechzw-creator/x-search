# Real Google results in the app (v3.2)

The app asks Google Programmable Search first (web, images, YouTube videos). If Google fails, the key is missing, or the free
100 searches/day are used up, it switches by itself to the built-in engines (DuckDuckGo, Bing, Mojeek) for the next hour.
Repeated searches are answered from memory and do not use the quota.

The key is NOT in this zip or in the source. It is added when the APK is built.

## 1. Give the key to the build (GitHub)
Repo > Settings > Secrets and variables > Actions > New repository secret. Add two secrets:
- `GOOGLE_API_KEY` = your API key
- `GOOGLE_CX` = your Search engine ID

The included workflow (`.github/workflows/build.yml`) already passes both secrets to the build.

(On your own computer: `gradlew assembleDebug -PgoogleApiKey=... -PgoogleCx=...`.)

## 2. Lock the key to this app (important: anyone can unzip an APK)
Google Cloud Console > APIs & Services > Credentials > your API key:
- Application restrictions > **Android apps** > Add: package `com.whitekid.xsearch` and the SHA-1 of the key that signs your APK
  (the app is always signed with `android/app/xsearch-release.jks`; each build prints its SHA-1 in the log under "Signing fingerprint").
- API restrictions > Restrict key > **Custom Search API** only.
The app already sends the package name and certificate with every request, so the locked key keeps working.

## Limits
100 free searches/day for the whole key (all users together), then about $5 per 1000 (set a daily cap in Cloud Console > Quotas).
Google returns at most the first 100 results of a search. The key is billed to you, so keep the restrictions on.
