# Google sign-in and Drive backup (optional) - one-time setup

x-search works fully as a **guest**. Signing in with Google only turns on backup and restore to the user's **own Google Drive**
(a hidden app folder). There is no Supabase, no server and no database of ours. x-search never sees a Google password: Android shows
Google's own account picker and the app only receives the name and email.

Until you finish the steps below, the "Sign in with Google" row shows a friendly "not set up yet" message and nothing else changes.

## Steps (about 15 minutes, Google Cloud Console)

1. Go to https://console.cloud.google.com and create a project (for example "x-search").
2. **APIs & Services > Library**: enable **Google Drive API**.
3. **APIs & Services > OAuth consent screen**: choose External, fill in the app name (x-search), support email and developer email.
   Add the scope `.../auth/drive.appdata` (it only reaches the app's own hidden folder). While the app is in "Testing", add your own Google
   accounts under **Test users**. Press **Publish app** when you are ready for everyone.
4. **APIs & Services > Credentials > Create credentials > OAuth client ID**:
   - Type **Web application** (name it "x-search web"). Copy its **Client ID**. This is the one the app needs.
   - Type **Android**: package name `com.whitekid.xsearch` and the **SHA-1** of your release key. Get it with
     `keytool -list -v -keystore android/app/xsearch-release.jks -alias xsearch -storepass xsearch-release`
     If you also install debug builds, add a second Android client with the debug SHA-1.
5. Open `android/app/src/main/res/values/strings.xml` and replace `PASTE_WEB_CLIENT_ID_HERE` with the Web client ID.
6. Build the app again (GitHub Actions). Settings > Account > **Sign in with Google** now works.

## Notes
- Needs Google Play services on the phone. Phones without it (some Huawei models) show a message; "Copy backup" and "Restore from clipboard" still work.
- The signed-in name and email are kept only in the app's private storage on the phone. "Sign out" removes them; "Delete my cloud data" removes the Drive backup.
- If your GitHub repo is public, move the keystore and its passwords into GitHub Secrets (the keystore lets anyone sign apps as you).
