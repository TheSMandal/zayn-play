plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.netlify.zaynplay.providersui"
    // Frozen toolchain (same as :app): compileSdk 36, minSdk 26.
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        // (v1.0.23) -Xskip-metadata-version-check, carried over from :app:
        // it only relaxes a check, and removing it risks a CI failure if
        // any dep carries newer Kotlin metadata. Revisit if the toolchain
        // unfreezes.
        freeCompilerArgs += "-Xskip-metadata-version-check"
    }

    buildFeatures {
        // (Phase 4 native Providers) Compose lives ONLY in :home-ui, :browse-ui, :account-ui and :providers-ui.
        // The Compose compiler plugin runs on all Kotlin sources of a
        // module with this flag on — keeping it off :app is what restores
        // the vendored com.lagradost.* files byte-identical to baseline.
        // The Compose Compiler Gradle plugin requires Kotlin 2.0+ and must
        // NOT be used at frozen Kotlin 1.9.24.
        compose = true
    }

    composeOptions {
        // (Phase 1) Official Compose-to-Kotlin map: compiler 1.5.14 targets
        // Kotlin 1.9.24. 1.5.15 targets Kotlin 1.9.25 and is INCOMPATIBLE
        // with this frozen toolchain — never take 1.5.15 here.
        kotlinCompilerExtensionVersion = "1.5.14"
    }
}

// (V1.0.4) Exactly ONE coroutines-core on every classpath: the patched jar
// in dependencies below (repo-root libs/, shared with :app). Any Maven
// coroutines-core — pulled transitively by coroutines-android, or anything
// else — would put a second BuildersKt next to it (the duplicate-class
// failure the multifile-part shim trial hit; VERIFY-1.0.4 §1). files()
// deps ignore excludes, so the patched jar survives this.
configurations.all {
    exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-core")
}

dependencies {
    // (Phase 3 native Providers) Jetpack Compose — Providers screens only.
    // BOM 2024.09.00 (Compose UI 1.7.0 / Material3 1.3.0) + compiler 1.5.14
    // for frozen Kotlin 1.9.24. Only the artifacts Browse needs: no
    // navigation-compose (Home is state, not routes), no activity-compose
    // (MainActivity keeps setContentView + a ComposeView), no Coil (poster
    // loading is a small OkHttp + BitmapFactory loader, see
    // ui/home/PosterImage.kt), no lifecycle-runtime-compose /
    // viewmodel-compose (collectAsState comes from the Compose runtime).
    // lifecycle-viewmodel-ktx 2.8.6 gives viewModelScope. Do NOT add
    // room-ktx or a Maven kotlinx-coroutines-core (forbidden, see above).
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // (Phase 4) Reuse the Home seam interfaces (HomeEngine/HomeSettings),
    // HomeItem/HomeProvider models and PosterLoader from :home-ui — one
    // poster cache, one card token set, no third copy of anything.
    implementation(project(":home-ui"))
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
    implementation(files("../libs/kotlinx-coroutines-core-1.8.1-patched.jar"))
    // OkHttp 4.12.0 for the poster loader (PosterImage.kt builds its own
    // client with its own disk cache; no shared cache, no engine type).
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.json:json:20251224")
}

// Force the frozen stdlib: transitive deps would otherwise pull a newer
// kotlin-stdlib whose metadata kotlinc 1.9.24 rejects (same rule as :app).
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
