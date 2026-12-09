import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The website the app wraps. Change it here, or build with -PsiteUrl=https://your-site.example
val siteUrl: String = ((project.findProperty("siteUrl") as String?) ?: "https://x-search-lfjm.onrender.com").trimEnd('/')

// Google Programmable Search (real Google results). NEVER write the key into this file or commit it:
// give it to the build as environment variables GOOGLE_API_KEY and GOOGLE_CX (GitHub: Settings > Secrets > Actions),
// or as -PgoogleApiKey=... -PgoogleCx=... on your own computer. Without them the app uses its built-in search engines.
val googleApiKey: String = ((project.findProperty("googleApiKey") as String?) ?: System.getenv("GOOGLE_API_KEY") ?: "").trim()
// Optional: an address of your OWN server (only for the old email-account feature). Leave empty: the app needs no server.
val serverUrl: String = ((project.findProperty("serverUrl") as String?) ?: System.getenv("SERVER_URL") ?: "").trim().trimEnd('/')
val googleCx: String = ((project.findProperty("googleCx") as String?) ?: System.getenv("GOOGLE_CX") ?: "").trim()

android {
    namespace = "com.whitekid.xsearch"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.whitekid.xsearch"
        minSdk = 26
        targetSdk = 34
        versionCode = 37
        versionName = "3.7"
        buildConfigField("String", "SITE_URL", "\"$siteUrl\"")
        buildConfigField("String", "GOOGLE_API_KEY", "\"$googleApiKey\"")
        buildConfigField("String", "GOOGLE_CX", "\"$googleCx\"")
        buildConfigField("String", "SERVER_URL", "\"$serverUrl\"")
        manifestPlaceholders["siteHost"] = URI(siteUrl).host
    }

    buildFeatures {
        buildConfig = true
    }

    // Signing key for the real (release) APK. It lives in this folder so every build is signed with the SAME key,
    // which is what lets a new version install over the old one.
    signingConfigs {
        create("release") {
            storeFile = file("xsearch-release.jks")
            storePassword = "xsearch-release"
            keyAlias = "xsearch"
            keyPassword = "xsearch-release"
        }
    }

    buildTypes {
        debug {
            // same key as release, so the Google sign-in fingerprint never changes between builds
            signingConfig = signingConfigs.getByName("release")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("org.jsoup:jsoup:1.17.2")
    // optional Google sign-in + backup to the user's own Google Drive (no Supabase, no server)
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation("com.google.android.gms:play-services-auth:21.2.0")
}

// The app carries its own copy of the website (assets/web) so it runs without the server.
// Every build refreshes that copy from the web/ folder, so editing web/x-search.html is all you need to do.
val syncWeb = tasks.register<Copy>("syncWeb") {
    from("../../web/x-search.html", "../../web/icon.svg", "../../web/manifest.webmanifest", "../../web/sw.js", "../../web/app-routes.js", "../../web/world.json")
    into("src/main/assets/web")
}
// team cards, league tables and stock quotes use the same JavaScript that the old server used; it now runs inside the page,
// and its web requests go through the phone (XSApp.httpGet). Each file is wrapped so it can load as a plain script.
val wrapWeb = tasks.register("wrapWeb") {
    val srcDir = file("../../web")
    val outDir = file("src/main/assets/web")
    inputs.dir(srcDir)
    outputs.files(File(outDir, "sports-local.js"), File(outDir, "freesearch-local.js"))
    doLast {
        outDir.mkdirs()
        listOf("sports" to "sports", "freesearch" to "free").forEach { (file, name) ->
            val code = File(srcDir, "$file.js").readText()
            File(outDir, "$file-local.js").writeText(
                "(window.__mods=window.__mods||{}).$name=(function(){'use strict';var module={exports:{}};var fetch=window.__nativeFetch;\n" +
                    code + "\nreturn module.exports})();\n"
            )
        }
    }
}
tasks.named("preBuild") { dependsOn(syncWeb, wrapWeb) }
