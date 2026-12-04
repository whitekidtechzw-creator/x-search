import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The website the app wraps. Change it here, or build with -PsiteUrl=https://your-site.example
val siteUrl: String = ((project.findProperty("siteUrl") as String?) ?: "https://x-search-lfjm.onrender.com").trimEnd('/')

android {
    namespace = "com.whitekid.xsearch"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.whitekid.xsearch"
        minSdk = 26
        targetSdk = 34
        versionCode = 24
        versionName = "2.37.2"
        buildConfigField("String", "SITE_URL", "\"$siteUrl\"")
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
// Every build refreshes that copy from the repo root, so editing x-search.html is all you need to do.
val syncWeb = tasks.register<Copy>("syncWeb") {
    from("../../x-search.html", "../../icon.svg", "../../manifest.webmanifest", "../../sw.js")
    into("src/main/assets/web")
}
tasks.named("preBuild") { dependsOn(syncWeb) }
