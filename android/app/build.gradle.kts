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
        versionCode = 6
        versionName = "1.5"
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
}
