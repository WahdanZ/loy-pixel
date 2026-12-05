import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

/** The repo root (android/..): the GIF pack, its catalogue and the golden fixtures live there. */
val repoRoot: File = rootDir.parentFile

/**
 * Packs the built-in GIF library into the APK straight from ../loy_pixel/gifs (no copies in git) and
 * turns ../loy_pixel/catalog.py (the single source of truth for labels and categories) into
 * catalog.json, so the app shows the same names as the desktop app.
 */
abstract class GenerateLoyAssets : DefaultTask() {
    @get:InputDirectory
    abstract val gifDir: DirectoryProperty

    @get:InputFile
    abstract val catalogFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val gifsOut = File(out, "gifs").apply { mkdirs() }
        val gifs = gifDir.get().asFile.listFiles { f -> f.name.endsWith(".gif", ignoreCase = true) }!!.sortedBy { it.name }
        check(gifs.isNotEmpty()) { "No GIFs found in ${gifDir.get().asFile}" }
        gifs.forEach { it.copyTo(File(gifsOut, it.name), overwrite = true) }

        val py = catalogFile.get().asFile.readText()
        val entry = Regex(
            "\"([A-Za-z0-9_\\-]+\\.gif)\"\\s*:\\s*\\{\\s*\"label\"\\s*:\\s*\"([^\"]*)\"\\s*,\\s*\"emoji\"\\s*:\\s*\"([^\"]*)\"" +
                "\\s*,\\s*\"category\"\\s*:\\s*\"([^\"]*)\"\\s*,\\s*\"blurb\"\\s*:\\s*\"([^\"]*)\"\\s*\\}",
        )
        val cats = Regex("\\(\"([a-z]+)\",\\s*\"([^\"]+)\"\\)")
        val catBlock = py.substringAfter("CATEGORIES", "").substringAfter("= [", "").substringBefore("]")
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        val known = entry.findAll(py).associate { it.groupValues[1] to it.groupValues }
        val sb = StringBuilder("{\n  \"categories\": [")
        sb.append(cats.findAll(catBlock).joinToString(", ") { "{\"id\": \"${esc(it.groupValues[1])}\", \"label\": \"${esc(it.groupValues[2])}\"}" })
        sb.append("],\n  \"gifs\": [\n")
        sb.append(
            gifs.joinToString(",\n") { f ->
                val g = known[f.name]
                if (g == null) {
                    "    {\"file\": \"${esc(f.name)}\"}"
                } else {
                    "    {\"file\": \"${esc(f.name)}\", \"label\": \"${esc(g[2])}\", \"emoji\": \"${esc(g[3])}\", " +
                        "\"category\": \"${esc(g[4])}\", \"blurb\": \"${esc(g[5])}\"}"
                }
            },
        )
        sb.append("\n  ]\n}\n")
        File(out, "catalog.json").writeText(sb.toString())
        logger.lifecycle("LOY Pixel: packed ${gifs.size} GIFs, ${known.size} catalogue entries")
    }
}

val generateLoyAssets = tasks.register<GenerateLoyAssets>("generateLoyAssets") {
    gifDir.set(File(repoRoot, "loy_pixel/gifs"))
    catalogFile.set(File(repoRoot, "loy_pixel/catalog.py"))
    outputDir.set(layout.buildDirectory.dir("generated/loyAssets"))
}

// Optional release key from CI secrets. Nothing is stored in the repo; without the secrets the
// release APK is signed with the local debug key (fine for sideloading tests, not for a store).
val releaseKeystore: File? = System.getenv("LOY_PIXEL_KEYSTORE_B64")?.takeIf { it.isNotBlank() }?.let { b64 ->
    layout.buildDirectory.file("signing/release.jks").get().asFile.apply {
        parentFile.mkdirs()
        writeBytes(Base64.getMimeDecoder().decode(b64.trim()))
    }
}

android {
    namespace = "io.github.wahdanz.loypixel"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.wahdanz.loypixel"
        minSdk = 26
        targetSdk = 35
        versionCode = 10102
        versionName = "1.1.0-beta.2"
        // Public half of the release-signing key (same as loy_pixel/update_signing.py). The in-app
        // updater installs nothing whose SHA256SUMS.txt signature does not verify against it.
        buildConfigField("String", "UPDATE_PUBLIC_KEY_HEX", "\"651c672047f5de0dcc6b48e7fdffc6b4fdd724e5acbadb467752e4efe486647a\"")
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("LOY_PIXEL_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("LOY_PIXEL_KEY_ALIAS")
                keyPassword = System.getenv("LOY_PIXEL_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (releaseKeystore != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        // Golden fixtures shared with the Python and JS ports, read in place (never copied).
        getByName("test").resources.srcDir(File(repoRoot, "mobile/test/fixtures"))
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all {
            it.systemProperty("loy.gifs", File(repoRoot, "loy_pixel/gifs").absolutePath)
        }
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.kotlin_module", "DebugProbesKt.bin")
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(generateLoyAssets, GenerateLoyAssets::outputDir)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")
    // Real org.json on the JVM (Android's copy is a stub in unit tests): reads the golden fixtures.
    testImplementation("org.json:json:20240303")
}
