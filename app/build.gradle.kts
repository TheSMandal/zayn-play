import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    // Phase B: @Serializable data classes in the vendored engine.
    id("org.jetbrains.kotlin.plugin.serialization")
    // (v1.0.18 P16-01) KSP drives the Room compiler (room-compiler below).
    id("com.google.devtools.ksp")
}

android {
    namespace = "app.netlify.zaynplay"
    // (v1.0.23) compileSdk 36, NOT 37: 36 was chosen for the removed
    // second player's AAR (minCompileSdk=37 in its aar-metadata,
    // verified from the published AAR). But Android SDK Platform 37 is
    // PREVIEW-CHANNEL ONLY (Android 17): the CI runner's stable
    // sdkmanager cannot find platforms;android-37 at all (CI
    // 46044264493: "Failed to find package 'platforms;android-37'"),
    // and AGP does not auto-download it (CI 46043729671). That player
    // is gone in v1.0.23, but compileSdk 36 STAYS: it is proven
    // building on CI and churning the toolchain buys nothing. AGP
    // 8.5.2 only WARNS about an untested compileSdk ("tested up to
    // 34", suppressible — see gradle.properties), it does not fail.
    // targetSdk stays 34: compileSdk changes only what the app may
    // compile against, not runtime behaviour on devices.
    compileSdk = 36

    defaultConfig {
        applicationId = "app.netlify.zaynplay"
        // (v1.0.23) minSdk 26: was REQUIRED by the removed second
        // player (its manifest declared minSdkVersion 26). The player
        // is gone, but 26 STAYS: the rhino and jackson-module-kotlin
        // PINNED notes below both need 26. Android 7.0/7.1 (API 24/25)
        // can no longer install or update the app.
        minSdk = 26
        targetSdk = 34
        // UI-review build only — never to be released as-is.
        // VERSION SCHEME (v0.2.10): review builds keep sequential
        // versionCodes (16, 17, 18, 19, ...). The FIRST real release
        // build MUST use versionCode >= 1000, so it can update-install
        // over every review build without an uninstall (Android refuses
        // a downgrade in versionCode even with the same signature).
        versionCode = 2187
        versionName = "2.1.87"
    }

    // (v1.0.25 F) ABI splits: :app:assembleRelease now produces
    // FIVE signed APKs -- one per ABI plus the universal APK --
    // all with the SAME versionCode and the SAME fixed-keystore
    // signing above, so every one update-installs over any older
    // release. No versionCodeOverride: AGP gives every split the
    // defaultConfig versionCode. Outputs (Gradle default names;
    // the assembly coordinator renames them to the release
    // assets ZaynPlay-1.0.25-<abi>.apk / -universal.apk):
    // app-arm64-v8a-release.apk, app-armeabi-v7a-release.apk,
    // app-x86-release.apk, app-x86_64-release.apk,
    // app-universal-release.apk (the universal build is the same
    // build as today's single app-release.apk -- only Gradle's
    // output filename changes once splits are on).
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = true
        }
    }

    // FIXED SIGNING (v0.2.10): every build — debug AND release — must be
    // signed with ONE fixed keystore, so each APK update-installs over
    // the previous one. Before v0.2.10 every CI run generated a fresh
    // debug keystore (v0.2.7/0.2.8/0.2.9 carried three different debug
    // certificates), so Android refused update-install and the user had
    // to uninstall first every time. The fixed keystore is the release
    // keystore, so review builds and the future release share one
    // signature. CI decodes the KEYSTORE_BASE64 secret to keystore.jks
    // and passes -PfixedKeystoreFile=... -PfixedKeystorePassword=...
    // -PfixedKeyAlias=... -PfixedKeyPassword=... -PrequireFixedSigning=true.
    // With requireFixedSigning=true the build FAILS rather than silently
    // falling back to a fresh debug keystore. Without it (local dev),
    // a missing keystore falls back to the default debug signing.
    val requireFixedSigning =
        providers.gradleProperty("requireFixedSigning").orNull == "true"
    val fixedKeystorePath =
        providers.gradleProperty("fixedKeystoreFile").orNull
            ?: System.getenv("KEYSTORE_FILE")
    val fixedKeystorePassword =
        providers.gradleProperty("fixedKeystorePassword").orNull
            ?: System.getenv("KEYSTORE_PASSWORD")
    val fixedKeyAlias =
        providers.gradleProperty("fixedKeyAlias").orNull
            ?: System.getenv("KEY_ALIAS")
    val fixedKeyPassword =
        providers.gradleProperty("fixedKeyPassword").orNull
            ?: System.getenv("KEY_PASSWORD")
    val hasFixedKeystore = fixedKeystorePath != null &&
        file(fixedKeystorePath).exists() &&
        fixedKeystorePassword != null && fixedKeyAlias != null &&
        fixedKeyPassword != null
    if (requireFixedSigning && !hasFixedKeystore) {
        throw GradleException(
            "requireFixedSigning=true but no usable fixed keystore found. " +
            "Pass -PfixedKeystoreFile=<path> -PfixedKeystorePassword=... " +
            "-PfixedKeyAlias=... -PfixedKeyPassword=... (CI decodes the " +
            "KEYSTORE_BASE64 secret to keystore.jks first). Refusing to " +
            "fall back to a fresh debug keystore: that would break " +
            "update-installs."
        )
    }
    signingConfigs {
        if (hasFixedKeystore) {
            create("fixed") {
                storeFile = file(fixedKeystorePath!!)
                storePassword = fixedKeystorePassword
                keyAlias = fixedKeyAlias
                keyPassword = fixedKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasFixedKeystore) signingConfig = signingConfigs.getByName("fixed")
        }
        debug {
            // The fixed keystore (above) signs debug builds too, so
            // every review APK updates over the previous one.
            isDebuggable = true
            if (hasFixedKeystore) signingConfig = signingConfigs.getByName("fixed")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        // (v1.0.23) -Xskip-metadata-version-check: was added for the
        // removed second player's AAR Kotlin metadata (mv 2.2.0, which
        // kotlinc 1.9.24 refuses to read — "Module was compiled with an
        // incompatible version of Kotlin", CI 46044585085). That player
        // is gone, but the flag STAYS: it only relaxes a check, and
        // removing it risks a CI failure if any other dep carries newer
        // metadata. Revisit if the toolchain unfreezes.
        freeCompilerArgs += "-Xskip-metadata-version-check"
    }

    buildFeatures {
        viewBinding = true
        // (Phase-1 Stabilization, Step 1) Compose lives ONLY in :home-ui.
        // the Compose compiler flag is OFF here, so the compiler plugin
        // never runs on :app and emits no $stable fields for the vendored
        // com.lagradost.* classes. MainActivity still references the
        // ComposeView *class* (plain androidx.compose.ui:ui dep below).
    }
}

// (v1.0.29 item 7) Fail fast when the FFmpeg audio extension AAR is
// missing or lacks a native lib for any ABI. A files() dependency on a
// missing AAR is silently IGNORED by Gradle — and because
// DefaultRenderersFactory loads FfmpegAudioRenderer by reflection, the
// build would then SUCCEED while shipping an APK with no software
// E-AC-3 decoder at all. So preBuild (every variant) requires
// app/libs/lib-decoder-ffmpeg-release.aar with jni/<abi>/libffmpegJNI.so
// for all four split ABIs. The AAR is produced by
// scripts/build-ffmpeg-extension.sh (run by the CI workflow before this
// build); run that script locally if you build outside CI.
val ffmpegExtensionAar = file("libs/lib-decoder-ffmpeg-release.aar")
tasks.named("preBuild") {
    doFirst {
        if (!ffmpegExtensionAar.exists()) {
            throw GradleException(
                "Missing app/libs/lib-decoder-ffmpeg-release.aar (FFmpeg audio " +
                    "extension, v1.0.29 item 7). Build it with " +
                    "scripts/build-ffmpeg-extension.sh (CI runs it before " +
                    ":app:assembleRelease) — refusing to ship an APK with no " +
                    "software E-AC-3 decoder."
            )
        }
        val requiredAbis = listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
        ZipFile(ffmpegExtensionAar).use { zip ->
            val missing = requiredAbis
                .map { "jni/$it/libffmpegJNI.so" }
                .filter { zip.getEntry(it) == null }
            if (missing.isNotEmpty()) {
                throw GradleException(
                    "FFmpeg audio extension AAR is missing native libs: $missing. " +
                        "Rebuild it with scripts/build-ffmpeg-extension.sh."
                )
            }
        }
    }
}

// (V1.0.4) Exactly ONE coroutines-core on every classpath: the patched jar
// in dependencies below. Any Maven coroutines-core — pulled transitively by
// coroutines-android, ktor-http, or anything else — would put a second
// BuildersKt next to it (the duplicate-class failure the multifile-part
// shim trial hit; VERIFY-1.0.4 §1). files() deps ignore excludes, so the
// patched jar survives this.
configurations.all {
    exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-core")
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")

    // Phase B — engine core (engine-design.md §2.3, versions PROVEN against
    // the frozen Kotlin 1.9.24 toolchain with a local kotlinc 1.9.24 probe:
    // the design's 2.3-metadata versions (ktor 3.5.0, serialization-json
    // 1.11.0, coroutines 1.11.0, nicehttp 0.4.18, ksoup 0.2.6,
    // cryptography 0.6.0) are REJECTED by kotlinc 1.9.24 — "can read
    // versions up to 2.0.0" — so the 1.9-readable versions below are used
    // instead. Toolchain stays frozen: AGP 8.5.2 / Kotlin 1.9.24 / SDK 34.
    // (Round 2: serialization-json 1.7.3 ALSO rejected — its runtime
    // requires Kotlin 2.0.0-RC1 (CI 45836444256 + local probe); 1.6.3
    // is the last 1.9-compatible release. Same for datetime 0.6.2.)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // (V1.0.4) Patched coroutines-core, NOT the Maven artifact: byte-identical
    // to kotlinx-coroutines-core-jvm 1.8.1 (Maven SHA-1
    // 00bb0e192bd7c2b6b8217440d36e9758e377e450) except BuildersKt.class gains
    // TWO methods, runBlockingK and runBlockingK$default, delegating to
    // BuildersKt__BuildersKt.runBlocking — the JVM names coroutines 1.11.0
    // gives runBlocking, which the live Phisher plugins call
    // (INVESTIGATION-3-runblocking.md). The patch was applied once
    // offline with ASM (PatchBuildersKt.java, kept with the trial notes in
    // verify-1.0.4/); re-run it if the core version ever changes. REMOVE the
    // patched jar and restore the Maven core line if coroutines is ever upgraded
    // to 1.11.0+, which ships runBlockingK natively.
    // The global exclude below is load-bearing: ANY Maven core on the classpath
    // (transitively pulled by coroutines-android, ktor-http, or anything else)
    // would put a second BuildersKt next to this jar — the duplicate-class
    // failure the multifile-part shim trial hit (VERIFY-1.0.4 §1). files() deps
    // are not affected by excludes, so the patched jar survives it.
    implementation(files("../libs/kotlinx-coroutines-core-1.8.1-patched.jar"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    // kotlinx-datetime 0.6.2: MainAPI date APIs. 0.5.0 has NO format
    // package (no DateTimeComponents.Format/byUnicodePattern); 0.8.0
    // (clone) needs Kotlin 2.x. 0.6.2 probe-compiles under kotlinc
    // 1.9.24 with the exact MainAPI usages, no version error.
    implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.6.2")
    // PINNED: later jackson-module-kotlin crashes on minSdk < 26.
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.13.1")
    implementation("org.jsoup:jsoup:1.22.1")
    // ktor-http only (MainAPI URL types). No ktor-client: the vendored
    // NiceHttp source uses OkHttp directly, not ktor-client.
    implementation("io.ktor:ktor-http:2.3.12")
    // PINNED: rhino 1.9.0+ needs minSdk 26.
    implementation("org.mozilla:rhino:1.8.1")
    // Media3 player stack (Phase C player; no media3-ui/cast/session).
    // PINNED 1.4.1: the last release whose AAR metadata allows
    // compileSdk 34 (verified: aar-metadata.properties minCompileSdk=34
    // for all five modules). 1.5.1 already needs 35, and the toolchain is
    // FROZEN at compileSdk 34 / AGP 8.5.2, so 1.9.3 fails
    // checkDebugAarMetadata (CI run 45835898352, 10 issues, all media3).
    // No Phase B code references androidx.media3, so the downgrade changes
    // no behaviour; the Phase C player targets 1.4.1 APIs.
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.4.1")
    implementation("androidx.media3:media3-common:1.4.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.4.1")
    // (v1.0.29 item 7) FFmpeg AUDIO extension (lib-decoder-ffmpeg,
    // Media3 1.4.1, built from source in CI — see
    // scripts/build-ffmpeg-extension.sh). There is NO prebuilt
    // androidx.media3 FFmpeg artifact on Google Maven or Maven
    // Central (both artifact names 404), and no community prebuilt
    // targets Media3 1.4.1 (anilbeesetti nextlib-media3ext starts at
    // 1.7.1; darkstar085 nextlib-extended-media3ext targets 1.11.1
    // + kotlin-stdlib 2.2.10), so the AAR is built from the official
    // androidx/media 1.4.1 sources + FFmpeg 6.0.1 with NDK r26b and
    // the CI workflow copies it to app/libs/ before this build.
    // A files() dep carries NO transitive deps — none are needed:
    // the AAR's lib-decoder / lib-exoplayer classes already arrive
    // via media3-exoplayer:1.4.1 above (its POM depends on
    // media3-decoder:1.4.1). The AAR contains ONE native lib per ABI
    // (libffmpegJNI.so, statically linking libavcodec/libavutil/
    // libswresample) — audio decoders only, built with
    // --disable-everything + the decoder list in the script, NO
    // --enable-gpl / --enable-version3 / --enable-nonfree (LGPL).
    // The preBuild check below fails the build instead of silently
    // shipping an APK without the decoder if the AAR is missing.
    implementation(files("libs/lib-decoder-ffmpeg-release.aar"))
    // (v2.1.87 owner order) libmpv FALLBACK engine. ExoPlayer stays
    // primary (DRM/HLS/DASH); when it cannot decode/advance a non-DRM
    // link, ZaynPlayer switches the SAME link to libmpv (the owner
    // proved libmpv plays titles ExoPlayer freezes on). Version
    // 0.5.1 is the LAST pure-Java dev.jdtech.mpv release (verified
    // from the published AAR 2026-12-18: MPVLib.java, no Kotlin
    // metadata, minSdk 26, minCompileSdk 1, all four ABIs) — 1.0.0+
    // and io.github.midasvo 1.5.1 are Kotlin 2.2.10 (midasvo also
    // pulls coroutines 1.11.0), which the frozen kotlinc 1.9.24 /
    // patched coroutines-core cannot safely consume. The AAR is
    // ~44 MB (native libs for 4 ABIs): universal APK grows by
    // roughly that much, each ABI split by ~11-13 MB. That size is
    // the owner's explicit trade for playback that works.
    // PINNED: conscrypt-android 2.5.3 crashes everything.
    implementation("org.conscrypt:conscrypt-android:2.5.2")
    // OkHttp 4.12.0 for the vendored NiceHttp source (its 5.3.2 binary is
    // Kotlin 2.3 metadata; 4.12.0 is mv 1.8.0). org.json is also NiceHttp's.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")
    implementation("org.json:json:20251224")
    // PreferenceManager (vendored DataStore). Base artifact only — no
    // preference-ktx, no Compose, no Coil, no Navigation, no nextlib.
    implementation("androidx.preference:preference:1.2.1")
    // NOT added (grep-proven: zero references in the vendored code):
    // fuzzywuzzy, juniversalchardet, cryptography (call sites rewritten
    // on javax.crypto).
    // v0.2.10 — missing host classes from the full plugin sweep
    // (SWEEP-0.2.10.md + the all-repo sweep): these ARE referenced by
    // live plugin code and were absent from the host dex.
    // Gson: XDMovies news one up in its own <clinit> (load-breaking)
    // plus 9 more plugins' content paths. Pure Java, no Kotlin
    // metadata risk. Version 2.10.1 covers every referenced member
    // (Gson/<init>/fromJson/toJson, JsonObject/JsonElement/JsonArray,
    // JsonParser.parseString, TypeToken subclasses).
    implementation("com.google.code.gson:gson:2.10.1")
    // ksoup (jsoup fork, com.fleeksoft.ksoup): 6 plugins' content
    // paths. Version 0.2.5 — NOT 0.2.6: 0.2.5 carries Kotlin metadata
    // mv 2.0.0 (readable by the frozen kotlinc 1.9.24), 0.2.6 is
    // mv 2.3.0 and is rejected (same blocker as Investigation A).
    // Its transitive kotlin-stdlib 2.2.0 is EXCLUDED and forced back
    // to 1.9.24 below — otherwise Gradle would upgrade the host
    // stdlib and kotlinc 1.9.24 would reject its own stdlib.
    implementation("com.fleeksoft.ksoup:ksoup-jvm:0.2.5") {
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
    }
    // NewPipe Extractor (YoutubeProvider's whole content path, 18
    // classes). Version v0.26.1 via JitPack — the newest version whose
    // referenced methods/fields are all present (v0.27.0 removed
    // Description.getContent()). The plugin never calls NewPipe.init,
    // so the host inits it once at startup (EngineApp) over OkHttp.
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.1")
    // Material (1.12.0 — the last release for compileSdk 34; 1.13.0
    // needs 35). The full sweep proves 209 plugins' dialog/settings
    // classes EXTEND BottomSheetDialogFragment (CfWebViewDialog,
    // Turnstile dialogs, provider Settings fragments) and 15+ plugins
    // instantiate Material widgets (TextInputEditText, MaterialButton,
    // MaterialSwitch, FloatingActionButton, MaterialAlertDialogBuilder)
    // in settings/dialog paths. Without the classes those screens
    // fail to load; with them, they can open. No Cloudflare solver is
    // added — a challenge dialog still cannot solve a challenge.
    implementation("com.google.android.material:material:1.12.0")
    // Brotli decoder: bigbull CizgiSiteProvider.fetchHtml news one up
    // to decompress a Brotli response body. Pure Java, tiny.
    implementation("org.brotli:dec:0.1.2")
    // (v1.0.18 P16-01) Room + Jetpack DataStore + secure storage.
    // Versions are the last releases built for the FROZEN Kotlin 1.9.24
    // toolchain (same metadata rule as the pinned deps above):
    // Room 2.6.1 and DataStore 1.1.1 both target Kotlin 1.9.24;
    // security-crypto 1.1.0-alpha06 is Java + Tink 1.7.0.
    // Room is used WITHOUT room-ktx (no suspend DAOs — the bridge is
    // synchronous by contract, and allowMainThreadQueries keeps it so);
    // DataStore needs coroutines, which the patched 1.8.1 core jar
    // (V1.0.4) already provides — the global core exclude above strips
    // the Maven core DataStore would otherwise pull in, so no second
    // BuildersKt can appear. Do NOT add room-ktx or a Maven
    // kotlinx-coroutines-core here.
    implementation("androidx.room:room-runtime:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    // (v2.1.29 size) biometric dep removed: zero references in tree
    // (PIN lock removed in v2.1.1); owner asked for safe size cuts.
    // (Phase-1 Stabilization, Step 1) Compose lives ONLY in :home-ui
    // (BOM 2024.09.00 + ui / ui-graphics / foundation / material3 there).
    // :app keeps ONLY the plain androidx.compose.ui:ui runtime artifact:
    // MainActivity references the ComposeView *class* (field, findViewById,
    // visibility) but never invokes a composable, so no compiler plugin is
    // needed here. lifecycle-viewmodel-ktx 2.8.6 is kept: MainActivity
    // constructs HomeViewModel via ViewModelProvider (harmless to keep).
    // Do NOT add room-ktx or a Maven kotlinx-coroutines-core (forbidden,
    // see above).
    implementation(project(":home-ui"))
    // (Phase 2 native Browse) Browse screens live in :browse-ui (same
    // split as :home-ui — Compose compiler stays off :app).
    implementation(project(":browse-ui"))
    // (Phase 3 native Account & Settings) Account/Settings screens live in
    // :account-ui (same split as :home-ui / :browse-ui — Compose compiler stays off :app).
    implementation(project(":account-ui"))
    // (Phase 4 native Providers) Providers screens live in :providers-ui
    // (same split as :home-ui / :browse-ui / :account-ui — Compose compiler stays off :app).
    implementation(project(":providers-ui"))
    // (Phase 5B native Player) Player controls live in :player-ui
    // (same split — Compose compiler stays off :app).
    implementation(project(":player-ui"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.6")
    // (v1.0.18 P17-16) WorkManager for scheduled auto-backup.
    // 2.9.0 is the last release built for Kotlin 1.9.24 / compileSdk 34.
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    // (v2.1.77 Network) WebView Proxy toggle: ProxyController /
    // ProxyConfig / WebViewFeature proxy override for the
    // extractor WebView. 1.11.0 is a Java artifact built for the
    // frozen Kotlin 1.9.24 / compileSdk 36 toolchain.
    implementation("androidx.webkit:webkit:1.11.0")
    // (v2.1.87) libmpv fallback engine — see the note above the
    // conscrypt pin. Pure-Java MPVLib; native libs per ABI.
    implementation("dev.jdtech.mpv:libmpv:0.5.1")
}

// Force the frozen stdlib: ksoup's transitive deps would otherwise
// pull kotlin-stdlib 2.2.0, whose metadata kotlinc 1.9.24 rejects.
configurations.all {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin" &&
            requested.name == "kotlin-stdlib"
        ) {
            useVersion("1.9.24")
            because("Frozen toolchain: kotlinc 1.9.24 cannot read newer stdlib metadata")
        }
    }
}
