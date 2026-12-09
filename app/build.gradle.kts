import com.android.build.api.artifact.SingleArtifact
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Properties
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("androidx.room")
}

/*
 * Release signing. The settings live in a properties file outside Git, named by the Gradle
 * property or environment variable THEMIS_KEYSTORE_PROPERTIES, or else keystore.properties at
 * the project root (which Git ignores). The key itself lives outside the project, backed up
 * away from the Mac. Changing the key later forces an uninstall, which erases every label, so
 * create it once:
 *
 *   keytool -genkeypair -v -keystore ~/themis-signing/themis-release.jks -alias themis -keyalg RSA -keysize 4096 -validity 10000
 *
 * The file holds four lines: storeFile=/absolute/path/themis-release.jks, storePassword=...,
 * keyAlias=themis, keyPassword=... A relative storeFile is read relative to the file itself.
 * With nothing set and no keystore.properties the release build is produced unsigned (and
 * cannot be installed); debug builds never need it. When THEMIS_KEYSTORE_PROPERTIES is set it
 * must name a file: a mistyped path fails the release packaging rather than quietly producing
 * an unsigned build or falling back to another file. Nothing here prints the file's contents
 * or its path.
 */
val namedKeystoreProperties: String? = (findProperty("THEMIS_KEYSTORE_PROPERTIES") as String?)?.takeIf { it.isNotBlank() }
    ?: System.getenv("THEMIS_KEYSTORE_PROPERTIES")?.takeIf { it.isNotBlank() }
val keystorePropertiesFile: File? = when (namedKeystoreProperties) {
    null -> rootProject.file("keystore.properties").takeIf { it.isFile }
    else -> file(namedKeystoreProperties).takeIf { it.isFile }
}
val keystoreProperties = Properties().apply {
    keystorePropertiesFile?.inputStream()?.use { load(it) }
}
/** Why release signing cannot go ahead, naming settings only, or null. Fails the release packaging, never a debug build. */
val signingProblem: String? = when {
    namedKeystoreProperties != null && keystorePropertiesFile == null ->
        "THEMIS_KEYSTORE_PROPERTIES is set but does not name a file."
    keystorePropertiesFile != null -> listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
        .filter { keystoreProperties.getProperty(it).isNullOrBlank() }
        .takeIf { it.isNotEmpty() }
        ?.let { "The release signing file lacks: ${it.joinToString(", ")}." }
    else -> null
}
if (signingProblem != null) {
    val message = signingProblem
    tasks.matching { it.name == "packageRelease" }.configureEach {
        doFirst { throw GradleException(message) }
    }
}

android {
    namespace = "codes.godwill.themis"
    compileSdk = 35

    defaultConfig {
        applicationId = "codes.godwill.themis"
        minSdk = 31
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        // The connected build's keystore test (src/androidTestConnected) runs on a phone only.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        val propertiesFile = keystorePropertiesFile
        if (propertiesFile != null && signingProblem == null) {
            create("release") {
                val store = File(keystoreProperties.getProperty("storeFile"))
                storeFile = if (store.isAbsolute) store else propertiesFile.absoluteFile.parentFile.resolve(store)
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // The debug build is a separate app that only ever holds made-up data. Its manifest
            // overlay (src/debug) removes the SMS permissions and the SMS receiver.
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            buildConfigField("boolean", "SECURE_WINDOW", "false")
            // Never asks for SMS access, so the onboarding's permission step is skipped.
            buildConfigField("boolean", "READS_SMS", "false")
            // The app lock starts off (made-up data only); it can be turned on in settings to try it.
            buildConfigField("boolean", "APP_LOCK_DEFAULT", "false")
        }
        release {
            // Not debuggable, so a connected computer cannot read the database with run-as.
            isDebuggable = false
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
            // Screenshots and the recent-apps preview are allowed: the owner shows the app off.
            // To block them again: "true" here and "SECURE_WINDOW" to "true" in verify<Variant>BuildConfig.
            // With the app lock on, the recent-apps preview stays hidden either way (SecureWindow.followLock).
            buildConfigField("boolean", "SECURE_WINDOW", "false")
            buildConfigField("boolean", "READS_SMS", "true")
            // The app lock is on from the first install; the owner can turn it off in settings.
            buildConfigField("boolean", "APP_LOCK_DEFAULT", "true")
        }
    }

    /*
     * Two products from one source tree, with the same application ID and signing key, so
     * either installs over the other and keeps the owner's data. "offline" is the default: it has
     * no HTTP client and no network library, and the barrier is the missing INTERNET permission,
     * which the merged-manifest check enforces. "connected" adds the optional AI
     * digest (phase 9): the INTERNET permission, a network security config that allows only
     * api.anthropic.com over TLS, and the code in src/connected. The checks below prove each.
     */
    flavorDimensions += "network"
    productFlavors {
        create("offline") {
            dimension = "network"
            isDefault = true
        }
        create("connected") {
            dimension = "network"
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
        // Room's MigrationTestHelper reads the exported schemas as assets of the app under test.
        // AGP 8.7 does not give Robolectric tests their own assets, so the debug (".dev") build
        // carries them: table shapes only, never data. The release build does not.
        getByName("debug").assets.srcDir("$projectDir/schemas")
        // The owner's private corpus helper, shared with the core tests. See copyPrivateCorpusHelper.
        getByName("test").java.srcDir(layout.buildDirectory.dir("generated/privateCorpusHelper"))
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    lint {
        // Compose 1.10 brings androidx.lifecycle 2.9.4, whose lint jar's LiveData detector is built
        // against a newer lint API than AGP 8.7.3's and crashes the release lint (an
        // IncompatibleClassChangeError in NonNullableMutableLiveDataDetector). Themis uses no
        // LiveData, so this one detector is switched off; every other lint check still runs.
        disable += "NullSafeMutableLiveData"
    }
}

room {
    // Committed to Git. Every schema version stays here so the next migration can be tested.
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(project(":core"))
    /*
     * Compose BOM 2026.03.01: Compose UI and foundation 1.10.6, Material 3 1.4.0. The newest BOM
     * whose libraries fit this build: each one's AAR metadata asks for compileSdk 35 and AGP 8.6
     * at most, and its POM for Kotlin stdlib 2.0.21 at most. Later BOMs bring Compose UI 1.11
     * (Kotlin stdlib 2.1.20) and then Material 3 1.5.0 (compileSdk 37, AGP 9.1, Kotlin 2.2.20),
     * which would force a toolchain upgrade; that is left for its own step.
     */
    implementation(platform("androidx.compose:compose-bom:2026.03.01"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    // Shape morphing for the loading mark (RoundedPolygon, Morph). 1.1.0: compileSdk 34, Kotlin stdlib 2.0.21.
    implementation("androidx.graphics:graphics-shapes:1.1.0")
    // Fold awareness: window size classes and the window's posture (hinge position, tabletop),
    // built from Jetpack WindowManager's FoldingFeature. 1.2.0: compileSdk 35, AGP 8.6, Kotlin stdlib 2.0.21.
    implementation("androidx.compose.material3.adaptive:adaptive:1.2.0")
    // WindowManager itself: 1.5.0, the version Compose UI 1.10.6 brings (adaptive 1.2.0 asks for
    // 1.4.0), declared so the version that ships is the one written here. compileSdk 34, Kotlin stdlib 2.0.21.
    implementation("androidx.window:window:1.5.0")
    // The splash screen on every supported Android version, with the animated mark. 1.2.0:
    // compileSdk 35, AGP 8.6, Kotlin stdlib 2.0.21.
    implementation("androidx.core:core-splashscreen:1.2.0")
    /*
     * Frosted-glass depth for the floating navigation (RenderEffect blur, Android 12+; minSdk is
     * 31). 1.1.1 is the newest Haze whose POM asks for Kotlin stdlib 2.0.21; 1.2.0 and later ask
     * for 2.1.0 or newer. Apache 2.0. It has no network code, and its only logging switch is a
     * compile-time constant LOG_ENABLED = false with no android.util.Log call in the AAR.
     */
    implementation("dev.chrisbanes.haze:haze:1.1.1")
    // Versions from the Compose BOM above.
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.work:work-runtime-ktx:2.10.5")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    // The app lock. 1.1.0 is the newest stable release on Google Maven (maven-metadata.xml lists
    // 1.2.0 and 1.4.0 as alpha, beta and rc only). BiometricPrompt with BIOMETRIC_STRONG or
    // DEVICE_CREDENTIAL needs Android 11 (API 30); minSdk is 31. Its manifest asks for
    // USE_BIOMETRIC and USE_FINGERPRINT; see the permission list below and src/main/AndroidManifest.xml.
    implementation("androidx.biometric:biometric:1.1.0")
    // MainActivity is a FragmentActivity, which BiometricPrompt needs. biometric 1.1.0's POM asks
    // for fragment 1.2.5 only; this pins the newest 1.8 patch on Google Maven (1.8.9). Its POM
    // floors are activity 1.8.1, lifecycle 2.6.1, savedstate 1.2.1, core-ktx 1.2.0 and Kotlin
    // stdlib 1.8.22, all at or below what this build already uses (activity 1.9.3, lifecycle
    // 2.8.7, core 1.15.0, Kotlin 2.0.21), so it raises nothing else. 1.9 is left for a later
    // review.
    implementation("androidx.fragment:fragment-ktx:1.8.9")
    // biometric 1.1.0 asks for appcompat 1.2.0 at run time (its POM's runtime scope); pinned here
    // to 1.7.1, the newest 1.7 patch on Google Maven. Its POM floors (activity 1.8.0, core 1.13.0,
    // fragment 1.5.4, lifecycle 2.6.1, savedstate 1.2.1, Kotlin stdlib 1.8.22) are all met by
    // this build. 1.8.0 is newer but its POM asks for Kotlin stdlib 2.1.20, above this build's
    // Kotlin 2.0.21, so it waits for the Kotlin upgrade.
    implementation("androidx.appcompat:appcompat:1.7.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:2.0.21")
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.room:room-testing:2.6.1")
    testImplementation("androidx.work:work-testing:2.10.5")
    // Compose tests under Robolectric (the lock gate and the activity's lock); version from the BOM.
    testImplementation(platform("androidx.compose:compose-bom:2026.03.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    // Screenshots of the design system under Robolectric (src/test/.../screenshots), recorded by
    // recordScreenshots only. 1.60.0 is the newest release this Kotlin 2.0.21 compiler can read:
    // from 1.61.0 the classes carry Kotlin 2.3 metadata (their POMs still say stdlib 2.0.21, but
    // the compiler refuses them). Apache 2.0. Test only: never in an APK.
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.60.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.60.0")

    // The keystore test that needs a real phone (src/androidTestConnected). AndroidX Test's 1.6
    // release set: runner 1.6.2 with ext-junit 1.2.1 and core 1.6.1, as the unit tests use.
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("junit:junit:4.13.2")
}

// ---- The private corpus helper ---------------------------------------------------------------
// The core module's PrivateCorpus helper is copied (code only, never data) into the app's test
// sources, so the app's end-to-end corpus test reads the corpus exactly as the core tests do.
val copyPrivateCorpusHelper by tasks.registering(Sync::class) {
    from(rootProject.file("core/src/test/kotlin/codes/godwill/themis/core/PrivateCorpus.kt"))
    into(layout.buildDirectory.dir("generated/privateCorpusHelper/codes/godwill/themis/core"))
}
tasks.matching { it.name.contains("UnitTest") && (it.name.startsWith("compile") || it.name.startsWith("ksp")) }
    .configureEach { dependsOn(copyPrivateCorpusHelper) }

// ---- Design screenshots -----------------------------------------------------------------------
// Besides the running app, the design is seen through Roborazzi
// renders of made-up data under Robolectric's native graphics. The tests live in the package
// codes.godwill.themis.screenshots and every ordinary unit-test run leaves them out, so they cost
// nothing in test<Variant>UnitTest, the pre-commit hook or CI. `./gradlew :app:recordScreenshots`
// runs them alone, on the offline debug build, and writes PNGs to app/build/outputs/roborazzi
// (build output, never committed: the .gitignore ignores build/ and *.png outside res).
// The connected build's own screens (the AI digest) are drawn by the connected debug build, from
// src/testConnected under codes.godwill.themis.screenshots.digest; `recordDigestScreenshots` runs
// those alone, `recordScreenshots` runs both.
val screenshotPackage = "codes/godwill/themis/screenshots/**"
val connectedScreenshotPackage = "codes/godwill/themis/screenshots/digest/**"
// The AI chat exists only in the connected build, so its screenshots (codes.godwill.themis.screenshots.chat,
// in src/testConnected) run on the connected debug build: `recordChatScreenshots` alone, `recordScreenshots` with the rest.
val chatScreenshotPackage = "codes/godwill/themis/screenshots/chat/**"
fun requested(task: String) = gradle.startParameter.taskNames.any { it == task || it.endsWith(":$task") }
val recordingScreenshots = requested("recordScreenshots")
val recordingDigestScreenshots = recordingScreenshots || requested("recordDigestScreenshots")
val recordingChatScreenshots = recordingScreenshots || requested("recordChatScreenshots")
tasks.withType<Test>().configureEach {
    val shots = when {
        recordingScreenshots && name == "testOfflineDebugUnitTest" -> listOf(screenshotPackage)
        name == "testConnectedDebugUnitTest" && (recordingDigestScreenshots || recordingChatScreenshots) ->
            listOfNotNull(connectedScreenshotPackage.takeIf { recordingDigestScreenshots }, chatScreenshotPackage.takeIf { recordingChatScreenshots })
        else -> null
    }
    if (shots != null) {
        include(shots)
        systemProperty("roborazzi.test.record", "true")
        // Draws elevation shadows and blur as a device would (Robolectric 4.12 and later).
        systemProperty("robolectric.pixelCopyRenderMode", "hardware")
        (findProperty("themis.board") as String?)?.let { systemProperty("themis.board", it) }
        outputs.upToDateWhen { false }
    } else {
        exclude(screenshotPackage)
    }
}
tasks.register("recordScreenshots") {
    group = "verification"
    description = "Renders the design system's screenshots (made-up data) into app/build/outputs/roborazzi."
    dependsOn("testOfflineDebugUnitTest", "testConnectedDebugUnitTest")
}
tasks.register("recordDigestScreenshots") {
    group = "verification"
    description = "Renders the connected build's AI digest screens (made-up data) into app/build/outputs/roborazzi/digest."
    dependsOn("testConnectedDebugUnitTest")
}
tasks.register("recordChatScreenshots") {
    group = "verification"
    description = "Renders the connected build's chat screenshots (made-up data) into app/build/outputs/roborazzi/chat."
    dependsOn("testConnectedDebugUnitTest")
}

// ---- No logging -----------------------------------------------------------------------------
// Fails the build if app or core code calls the Android log or prints to the console, or if the
// app allows Room a destructive migration.
// Test sources may print counts; production sources may not print anything.
/**
 * The rules, apart from the task so they can be checked on their own: [violates] decides every
 * line, and [selfTest] runs it over lines that must be caught and lines that must not, before
 * any source is read. A rule that stops catching its line fails the build.
 */
object NoLoggingRules {
    val forbidden = listOf(
        // Android's log, by import or by full name, and its calls.
        Regex("""\bandroid\.util\.Log\b"""),
        Regex("""(?<![\w.])Log\.(v|d|i|w|e|wtf|println)\s*\("""),
        // The console: Kotlin's print and println, also by full name or an aliased import.
        Regex("""(?<![\w.])print(ln)?\s*\("""),
        Regex("""\bkotlin\s*\.\s*io\s*\.\s*print(ln)?\b"""),
        Regex("""\bSystem\s*\.\s*(out|err)\b"""),
        Regex("""\.printStackTrace\s*\("""),
        Regex("""\bdumpStack\b"""),
        // Java's own logging, which Android forwards to the system log.
        Regex("""\bjava\s*\.\s*util\s*\.\s*logging\b"""),
        Regex("""\bLogger\s*\.\s*getLogger\b"""),
        Regex("""\bSystem\s*\.\s*getLogger\b"""),
        Regex("""^\s*import\s+(android\.util\.Log|java\.util\.logging)\b"""),
        Regex("""\bTimber\b"""),
        // A network library's request logger, or the Anthropic SDK's own (switched by ANTHROPIC_LOG).
        Regex("""\bHttpLoggingInterceptor\b"""),
        Regex("""\bokhttp3\s*\.\s*logging\b"""),
        Regex("""\bANTHROPIC_LOG\b"""),
        // Not logging, but just as unrecoverable: a destructive fallback wipes the owner's labels.
        Regex("""fallbackToDestructiveMigration"""),
    )

    fun violates(line: String): Boolean = forbidden.any { it.containsMatchIn(line) }

    /** Each must be caught. Synthetic code, never a real message. */
    val mustCatch = listOf(
        "import android.util.Log",
        "import android.util.Log as L",
        "android.util.Log.d(\"t\", \"m\")",
        "Log.d(\"t\", \"m\")",
        "Log.wtf(\"t\", \"m\")",
        "println(\"x\")",
        "print(x)",
        "kotlin.io.println(\"x\")",
        "kotlin.io.print(x)",
        "import kotlin.io.println",
        "import kotlin.io.println as say",
        "System.out.println(x)",
        "System.err.write(1)",
        "error.printStackTrace()",
        "Thread.dumpStack()",
        "import java.lang.Thread.dumpStack",
        "import java.util.logging.Logger",
        "import java.util.logging.*",
        "java.util.logging.Logger.getGlobal().info(\"x\")",
        "val log = Logger.getLogger(\"x\")",
        "System.getLogger(\"x\").log(level, \"y\")",
        "Timber.d(\"x\")",
        "import okhttp3.logging.HttpLoggingInterceptor",
        "val logger = HttpLoggingInterceptor()",
        "System.getenv(\"ANTHROPIC_LOG\")",
        ".fallbackToDestructiveMigration()",
    )

    /** Each must pass: ordinary code that only looks alike. */
    val mustPass = listOf(
        "val printer = 1",
        "blueprint(x)",
        "fun reprint() = Unit",
        "val text = \"Login\"",
        "catalog.d(x)",
        "dialog.dismiss()",
        "Thread.sleep(1)",
        "val logger = 3",
        "// the log of changes",
    )

    /** The names of the lines that are decided wrongly; empty when every rule works. */
    fun selfTest(): List<String> =
        mustCatch.filterNot(::violates).map { "not caught: $it" } + mustPass.filter(::violates).map { "wrongly caught: $it" }
}

abstract class VerifyNoLoggingTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun verify() {
        val broken = NoLoggingRules.selfTest()
        if (broken.isNotEmpty()) throw GradleException("The no-logging rules are broken:\n" + broken.joinToString("\n"))
        val problems = sources.asFileTree.files.sorted().flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line ->
                if (NoLoggingRules.violates(line)) "${file.path}:${index + 1}" else null
            }
        }
        if (problems.isNotEmpty()) {
            throw GradleException("Logging, console output or a destructive migration in production sources:\n" + problems.joinToString("\n"))
        }
        report.get().asFile.writeText(
            "rules checked against ${NoLoggingRules.mustCatch.size + NoLoggingRules.mustPass.size} lines; " +
                "checked ${sources.asFileTree.files.size} files\n",
        )
    }
}

val verifyNoLogging by tasks.registering(VerifyNoLoggingTask::class) {
    group = "verification"
    description = "Fails if app or core production code logs or prints."
    sources.from(
        fileTree("src") {
            include("main/**/*.kt", "main/**/*.java", "debug/**/*.kt", "release/**/*.kt")
            // The product flavors' own code, the connected build's network client included.
            include("offline/**/*.kt", "offline/**/*.java", "connected/**/*.kt", "connected/**/*.java")
        },
        rootProject.fileTree("core/src/main") { include("**/*.kt", "**/*.java") },
    )
    report.set(layout.buildDirectory.file("reports/verifyNoLogging.txt"))
}
tasks.named("preBuild") { dependsOn(verifyNoLogging) }

// ---- The final merged manifest ----------------------------------------------------------------
// A library can add a permission unnoticed, so the manifest that is actually packaged is read
// after merging and must ask for exactly the permissions listed below, no more and no fewer: a
// new one (INTERNET, READ_CONTACTS, anything) fails the build until it is reviewed and added
// here. The release build must also not be debuggable, and no build may allow backup.
abstract class VerifyMergedManifestTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifest: RegularFileProperty

    /** Every permission the merged manifest must ask for, and the only ones it may. */
    @get:Input
    abstract val allowedPermissions: SetProperty<String>

    @get:Input
    abstract val mayBeDebuggable: Property<Boolean>

    /** The connected build: the application must name a network security config and must not allow cleartext. */
    @get:Input
    abstract val requiresNetworkConfig: Property<Boolean>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun verify() {
        val androidNs = "http://schemas.android.com/apk/res/android"
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val document = factory.newDocumentBuilder().parse(manifest.get().asFile)
        val requested = listOf("uses-permission", "uses-permission-sdk-23").flatMap { tag ->
            val nodes = document.getElementsByTagName(tag)
            (0 until nodes.length).map { (nodes.item(it) as org.w3c.dom.Element).getAttributeNS(androidNs, "name") }
        }.toSet()
        val allowed = allowedPermissions.get()
        val problems = mutableListOf<String>()
        (requested - allowed).sorted().forEach { problems += "asks for a permission that is not on the list: $it" }
        (allowed - requested).sorted().forEach { problems += "does not ask for listed permission $it" }
        val application = document.getElementsByTagName("application").item(0) as org.w3c.dom.Element
        if (!mayBeDebuggable.get() && application.getAttributeNS(androidNs, "debuggable") == "true") {
            problems += "is debuggable"
        }
        if (application.getAttributeNS(androidNs, "allowBackup") != "false") problems += "allows backup"
        val networkConfig = application.getAttributeNS(androidNs, "networkSecurityConfig")
        if (requiresNetworkConfig.get()) {
            if (networkConfig.isBlank()) problems += "has no network security config"
            // The one file verify<Variant>NetworkSecurityConfig reads; any other would go unchecked.
            else if (networkConfig != "@xml/network_security_config") problems += "names a network security config other than @xml/network_security_config"
            if (application.getAttributeNS(androidNs, "usesCleartextTraffic") == "true") problems += "allows cleartext traffic"
        } else if (networkConfig.isNotBlank()) {
            problems += "names a network security config, which only the connected build may"
        }
        if (problems.isNotEmpty()) {
            throw GradleException("Merged manifest ${manifest.get().asFile.path}:\n" + problems.joinToString("\n"))
        }
        report.get().asFile.writeText("permissions: ${requested.sorted().joinToString(", ")}\n")
    }
}

// ---- The connected build's network security config ---------------------------------------------
// The file that actually ships: read from the packaged APK, in Android's binary XML, after every
// overlay and library has been merged. The APK must hold exactly one network security config, and
// the merged-manifest check makes sure the application names @xml/network_security_config. Fails, and deletes the APK, unless:
// the base config refuses cleartext and trusts no certificate authority at all (an empty
// <trust-anchors/>); there is exactly one domain config, for api.anthropic.com alone (no
// subdomains), refusing cleartext, trusting the system's authorities only; there are no debug
// overrides; and nothing anywhere trusts user-added certificates (src="user") or overrides pins.
/** A small DOM of Android's binary XML: enough for the network security config. */
class AxmlElement(val name: String, val attributes: Map<String, String>) {
    val children = mutableListOf<AxmlElement>()
    val text = StringBuilder()
    fun elements(tag: String) = children.filter { it.name == tag }
    override fun toString(): String = "<$name>"
}

/** Parses Android's compiled binary XML (the ResChunk format of frameworks/base/libs/androidfw/ResourceTypes.h). */
object Axml {
    fun parse(data: ByteArray): AxmlElement {
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        if (b.getShort(0).toInt() != 0x0003) throw GradleException("Not Android binary XML.")
        var strings = emptyList<String>()
        val stack = ArrayDeque<AxmlElement>()
        var root: AxmlElement? = null
        var at = b.getShort(2).toInt() and 0xFFFF
        while (at + 8 <= data.size) {
            val type = b.getShort(at).toInt() and 0xFFFF
            val headerSize = b.getShort(at + 2).toInt() and 0xFFFF
            val size = b.getInt(at + 4)
            if (size < 8 || at + size > data.size) throw GradleException("Damaged binary XML.")
            when (type) {
                0x0001 -> strings = stringPool(b, data, at)
                0x0102 -> { // start element
                    val ext = at + headerSize
                    val name = strings[b.getInt(ext + 4)]
                    val attrStart = b.getShort(ext + 8).toInt() and 0xFFFF
                    val attrSize = b.getShort(ext + 10).toInt() and 0xFFFF
                    val attrCount = b.getShort(ext + 12).toInt() and 0xFFFF
                    val attributes = linkedMapOf<String, String>()
                    for (i in 0 until attrCount) {
                        val a = ext + attrStart + i * attrSize
                        val attrName = strings[b.getInt(a + 4)]
                        val raw = b.getInt(a + 8)
                        val dataType = data[a + 15].toInt() and 0xFF
                        val value = b.getInt(a + 16)
                        attributes[attrName] = when {
                            raw >= 0 -> strings[raw]
                            dataType == 0x03 -> strings[value]
                            dataType == 0x12 -> if (value != 0) "true" else "false"
                            dataType == 0x01 -> "@0x" + Integer.toHexString(value)
                            else -> "?type$dataType:$value"
                        }
                    }
                    val element = AxmlElement(name, attributes)
                    stack.lastOrNull()?.children?.add(element) ?: run {
                        if (root != null) throw GradleException("Binary XML with two roots.")
                        root = element
                    }
                    stack.addLast(element)
                }
                0x0103 -> stack.removeLastOrNull() ?: throw GradleException("Damaged binary XML.")
                0x0104 -> stack.lastOrNull()?.text?.append(strings[b.getInt(at + headerSize)])
            }
            at += size
        }
        return root ?: throw GradleException("Binary XML with no element.")
    }

    private fun stringPool(b: ByteBuffer, data: ByteArray, at: Int): List<String> {
        val count = b.getInt(at + 8)
        val utf8 = b.getInt(at + 16) and 0x100 != 0
        val stringsStart = at + b.getInt(at + 20)
        val offsets = at + (b.getShort(at + 2).toInt() and 0xFFFF)
        return (0 until count).map { i ->
            var p = stringsStart + b.getInt(offsets + 4 * i)
            if (utf8) {
                if (data[p].toInt() and 0x80 != 0) p += 2 else p += 1 // length in characters
                var length = data[p].toInt() and 0xFF
                if (length and 0x80 != 0) { length = ((length and 0x7F) shl 8) or (data[p + 1].toInt() and 0xFF); p += 2 } else p += 1
                String(data, p, length, Charsets.UTF_8)
            } else {
                var length = b.getShort(p).toInt() and 0xFFFF
                if (length and 0x8000 != 0) { length = ((length and 0x7FFF) shl 16) or (b.getShort(p + 2).toInt() and 0xFFFF); p += 4 } else p += 2
                String(data, p, length * 2, Charsets.UTF_16LE)
            }
        }
    }
}

object NetworkSecurityConfigRules {
    const val HOST = "api.anthropic.com"

    /** Every rule [root] breaks; empty when it allows TLS to [HOST] alone. */
    fun problems(root: AxmlElement): List<String> {
        val problems = mutableListOf<String>()
        fun walk(e: AxmlElement, visit: (AxmlElement) -> Unit) { visit(e); e.children.forEach { walk(it, visit) } }
        if (root.name != "network-security-config") return listOf("the root is <${root.name}>, not <network-security-config>")
        root.children.map { it.name }.filter { it !in setOf("base-config", "domain-config") }.forEach { problems += "has <$it>, which is not allowed" }
        walk(root) { e ->
            if (e.attributes["src"] == "user") problems += "trusts user-added certificates in <${e.name}>"
            if (e.attributes.containsKey("overridePins")) problems += "overrides pins in <${e.name}>"
        }
        val bases = root.elements("base-config")
        if (bases.size != 1) problems += "has ${bases.size} <base-config> elements, not one"
        bases.forEach { base ->
            if (base.attributes["cleartextTrafficPermitted"] != "false") problems += "the base config does not set cleartextTrafficPermitted=\"false\""
            base.children.map { it.name }.filter { it != "trust-anchors" }.forEach { problems += "the base config has <$it>" }
            val anchors = base.elements("trust-anchors")
            if (anchors.size != 1 || anchors.single().children.isNotEmpty()) problems += "the base config does not have exactly one empty <trust-anchors/>"
        }
        val domains = root.elements("domain-config")
        if (domains.size != 1) problems += "has ${domains.size} <domain-config> elements, not one"
        domains.forEach { config ->
            if (config.attributes["cleartextTrafficPermitted"] != "false") problems += "the domain config does not set cleartextTrafficPermitted=\"false\""
            config.children.map { it.name }.filter { it !in setOf("domain", "trust-anchors") }.forEach { problems += "the domain config has <$it>" }
            val names = config.elements("domain")
            if (names.size != 1 || names.single().text.toString().trim() != HOST) problems += "the domain config is not for $HOST alone"
            if (names.any { it.attributes["includeSubdomains"] != "false" }) problems += "the domain config does not set includeSubdomains=\"false\""
            val anchors = config.elements("trust-anchors")
            val certificates = anchors.flatMap { it.children }
            if (anchors.size != 1 || certificates.size != 1 || certificates.single().name != "certificates" ||
                certificates.single().attributes != mapOf("src" to "system")
            ) {
                problems += "the domain config does not trust the system's authorities alone"
            }
        }
        return problems
    }
}

abstract class VerifyNetworkSecurityConfigTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val apkFolder: DirectoryProperty

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun verify() {
        val apks = apkFolder.get().asFile.walkTopDown().filter { it.isFile && it.extension == "apk" }.toList()
        if (apks.isEmpty()) throw GradleException("No APK found to check.")
        val problems = mutableListOf<String>()
        val found = mutableListOf<String>()
        for (apk in apks) {
            // A release build shortens resource paths (res/xml/network_security_config.xml becomes
            // something like res/Ab.xml), so every compiled XML file is read and the network
            // security configs are picked out by their root element. There must be exactly one.
            val configs = ZipFile(apk).use { zip ->
                zip.entries().asSequence()
                    .filter { it.name.startsWith("res/") && it.name.endsWith(".xml") }
                    .mapNotNull { entry ->
                        val root = runCatching { Axml.parse(zip.getInputStream(entry).use { it.readBytes() }) }.getOrNull()
                        root?.takeIf { it.name == "network-security-config" }?.let { entry.name to it }
                    }
                    .toList()
            }
            if (configs.size != 1) {
                problems += "${apk.name} holds ${configs.size} network security configs, not one"
                continue
            }
            val (path, root) = configs.single()
            found += "${apk.name}:$path"
            NetworkSecurityConfigRules.problems(root).forEach { problems += "${apk.name} $path: $it" }
        }
        if (problems.isNotEmpty()) ApkChecks.failAndDelete(apks, listOf("Network security config:") + problems)
        report.get().asFile.writeText(
            "${found.joinToString(", ")} allows TLS to ${NetworkSecurityConfigRules.HOST} only, with the system's authorities, and no cleartext\n",
        )
    }
}

// ---- The release BuildConfig ---------------------------------------------------------------------
// The release build must allow screenshots (the owner's choice, pinned so a flip is deliberate),
// must read SMS, and must start with the app lock on. Read
// from the variant's own BuildConfig fields, so a changed buildConfigField fails every build,
// debug unit tests included, not only a release build.
abstract class VerifyBuildConfigTask : DefaultTask() {
    @get:Input
    abstract val fields: MapProperty<String, String>

    @get:Input
    abstract val required: MapProperty<String, String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun verify() {
        val actual = fields.get()
        val problems = required.get().filter { (name, value) -> actual[name] != value }
            .map { (name, value) -> "$name must be $value, is ${actual[name]}" }
        if (problems.isNotEmpty()) throw GradleException("Release BuildConfig:\n" + problems.joinToString("\n"))
        report.get().asFile.writeText(required.get().keys.sorted().joinToString(", ", postfix = " as required\n"))
    }
}

// ---- What the release DEX holds ------------------------------------------------------------------
// Compose previews and their sample data (codes.godwill.themis.ui.preview) belong to the debug
// source set only, and the offline build carries no HTTP client and no network library. Reads every
// classes*.dex in the release APK and fails if a class in a forbidden package is defined there, if a
// forbidden type is referenced anywhere (by any class, the libraries' included), if a class of the
// app's own (codes.godwill) calls a forbidden network method, or if a required class, type or call is
// missing. The required ones are the connected build's own network client, so the same check proves
// it can tell the two builds apart, and that the call scan sees a call that is there. The DEX is
// parsed directly (header, string, type, method and class tables, and each method's bytecode), so
// this needs no SDK tool and runs offline. Release is not minified, so class names are kept. A
// failing check deletes the APK it read, so a build that fails it leaves nothing to install.
abstract class VerifyReleaseDexTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val apkFolder: DirectoryProperty

    /** No class in these packages may be defined. */
    @get:Input
    abstract val forbiddenPackages: ListProperty<String>

    /** No type whose descriptor starts with one of these may be referenced, such as "Ljava/net/HttpURLConnection;". */
    @get:Input
    abstract val forbiddenTypes: ListProperty<String>

    /**
     * No class of the app's own ([callerPrefix]) may call these, written "Ljava/net/URL;->openStream"
     * (one method by name, every overload) or "Ljava/net/HttpURLConnection;->*" (any method of the class).
     */
    @get:Input
    abstract val forbiddenCalls: ListProperty<String>

    /** The classes whose calls are checked: the app's and the core's own. */
    @get:Input
    abstract val callerPrefix: Property<String>

    /** Classes under these descriptor prefixes may make the forbidden calls: the connected build's network client. */
    @get:Input
    abstract val callersAllowed: ListProperty<String>

    /** Each of these calls must be made by an allowed caller, so the scan is known to see calls. */
    @get:Input
    abstract val requiredCalls: ListProperty<String>

    /** Each of these classes must be defined. */
    @get:Input
    abstract val requiredClasses: ListProperty<String>

    /** Each of these types must be referenced. */
    @get:Input
    abstract val requiredTypes: ListProperty<String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun verify() {
        val apks = apkFolder.get().asFile.walkTopDown().filter { it.isFile && it.extension == "apk" }.toList()
        if (apks.isEmpty()) throw GradleException("No release APK found to check.")
        val prefixes = forbiddenPackages.get().map { "L" + it.replace('.', '/') + "/" }
        val defined = sortedSetOf<String>()
        val referenced = sortedSetOf<String>()
        val calls = sortedSetOf<String>() // "caller class|callee class->name"
        for (apk in apks) {
            ZipFile(apk).use { zip ->
                for (entry in zip.entries().asSequence().filter { Regex("""classes\d*\.dex""").matches(it.name) }) {
                    val dex = DexReader(zip.getInputStream(entry).use { it.readBytes() })
                    defined += dex.classes()
                    referenced += dex.types()
                    calls += dex.calls(callerPrefix.get())
                }
            }
        }
        if (defined.isEmpty()) ApkChecks.failAndDelete(apks, listOf("The release APK defines no classes; the DEX check read nothing."))
        val problems = mutableListOf<String>()
        defined.filter { name -> prefixes.any { name.startsWith(it) } }.forEach { problems += "defines forbidden class $it" }
        referenced.filter { type -> forbiddenTypes.get().any { type.startsWith(it) } }.forEach { problems += "references forbidden type $it" }
        fun matches(callee: String, rule: String) = if (rule.endsWith("->*")) callee.startsWith(rule.dropLast(1)) else callee == rule
        val allowed = callersAllowed.get()
        for (call in calls) {
            val (caller, callee) = call.split('|', limit = 2)
            if (allowed.any { caller.startsWith(it) }) continue
            if (forbiddenCalls.get().any { matches(callee, it) }) problems += "$caller calls forbidden network method $callee"
        }
        for (required in requiredCalls.get()) {
            if (calls.none { call -> call.substringAfter('|') == required && allowed.any { call.startsWith(it) } }) {
                problems += "no allowed class calls required method $required"
            }
        }
        requiredClasses.get().map { "L" + it.replace('.', '/') + ";" }.filter { it !in defined }.forEach { problems += "does not define required class $it" }
        requiredTypes.get().filter { it !in referenced }.forEach { problems += "does not reference required type $it" }
        if (problems.isNotEmpty()) ApkChecks.failAndDelete(apks, listOf("Release DEX:") + problems)
        report.get().asFile.writeText(
            "${defined.size} classes, ${referenced.size} types and ${calls.size} calls from ${callerPrefix.get()} checked; " +
                "none in ${forbiddenPackages.get().joinToString(", ")}; " +
                "no type starting ${forbiddenTypes.get().joinToString(", ").ifEmpty { "(none listed)" }}; " +
                "no call to ${forbiddenCalls.get().joinToString(", ")} outside ${allowed.joinToString(", ").ifEmpty { "(nowhere)" }}; " +
                "required present: ${(requiredClasses.get() + requiredTypes.get() + requiredCalls.get()).joinToString(", ").ifEmpty { "(none listed)" }}\n",
        )
    }
}

object ApkChecks {
    /** Deletes [apks], so a build that fails a check leaves nothing to install, then fails with [lines]. */
    fun failAndDelete(apks: List<File>, lines: List<String>): Nothing {
        apks.forEach { it.delete() }
        throw GradleException(lines.joinToString("\n") + "\nThe APK was deleted.")
    }
}

/**
 * Reads what the release check needs from one DEX file (the format of
 * source.android.com/docs/core/runtime/dex-format): the classes it defines, every type it
 * references, and every method each class calls, by decoding each method's bytecode.
 */
class DexReader(private val dex: ByteArray) {
    private val buffer = ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN)

    init {
        if (dex.size < 0x70 || String(dex, 0, 4, Charsets.US_ASCII) != "dex\n") throw GradleException("Not a DEX file.")
    }

    private val stringIdsOff = buffer.getInt(0x3C)
    private val typeIdsSize = buffer.getInt(0x40)
    private val typeIdsOff = buffer.getInt(0x44)
    private val methodIdsSize = buffer.getInt(0x58)
    private val methodIdsOff = buffer.getInt(0x5C)
    private val classDefsSize = buffer.getInt(0x60)
    private val classDefsOff = buffer.getInt(0x64)

    private fun string(index: Int): String {
        var at = buffer.getInt(stringIdsOff + 4 * index)
        while (dex[at].toInt() and 0x80 != 0) at++ // the ULEB128 length
        at++
        var end = at
        while (dex[end].toInt() != 0) end++
        return String(dex, at, end - at, Charsets.UTF_8) // MUTF-8; descriptors and names checked here are ASCII
    }

    private fun type(index: Int): String = string(buffer.getInt(typeIdsOff + 4 * index))

    /** "Ljava/net/URL;->openStream" for method [index]. */
    private fun method(index: Int): String {
        require(index in 0 until methodIdsSize) { "method index out of range" }
        val at = methodIdsOff + 8 * index
        val owner = type(buffer.getShort(at).toInt() and 0xFFFF)
        return owner + "->" + string(buffer.getInt(at + 4))
    }

    fun classes(): List<String> = (0 until classDefsSize).map { i -> type(buffer.getInt(classDefsOff + 32 * i)) }

    fun types(): List<String> = (0 until typeIdsSize).map(::type)

    /** "caller|callee" for every invoke in a class whose descriptor starts with [callerPrefix]. */
    fun calls(callerPrefix: String): Set<String> {
        val out = HashSet<String>()
        for (i in 0 until classDefsSize) {
            val def = classDefsOff + 32 * i
            val caller = type(buffer.getInt(def))
            if (!caller.startsWith(callerPrefix)) continue
            val dataOff = buffer.getInt(def + 24)
            if (dataOff == 0) continue
            for (codeOff in codeOffsets(dataOff)) {
                for (callee in invokes(codeOff)) out += "$caller|${method(callee)}"
            }
        }
        return out
    }

    private var cursor = 0
    private fun uleb(): Int {
        var result = 0
        var shift = 0
        while (true) {
            val b = dex[cursor++].toInt() and 0xFF
            result = result or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
        }
    }

    /** The code_item offsets of a class_data_item's methods. */
    private fun codeOffsets(dataOff: Int): List<Int> {
        cursor = dataOff
        val staticFields = uleb()
        val instanceFields = uleb()
        val directMethods = uleb()
        val virtualMethods = uleb()
        repeat(2 * (staticFields + instanceFields)) { uleb() }
        val out = ArrayList<Int>()
        repeat(directMethods + virtualMethods) {
            uleb() // method_idx_diff
            uleb() // access_flags
            val code = uleb()
            if (code != 0) out += code
        }
        return out
    }

    /** The method indexes every invoke instruction of the code_item at [codeOff] names. */
    private fun invokes(codeOff: Int): List<Int> {
        val insnsSize = buffer.getInt(codeOff + 12)
        val start = codeOff + 16
        fun unit(at: Int): Int = buffer.getShort(start + 2 * at).toInt() and 0xFFFF
        val out = ArrayList<Int>()
        var pc = 0
        while (pc < insnsSize) {
            val first = unit(pc)
            val op = first and 0xFF
            val width = when {
                first == 0x0100 -> 4 + 2 * unit(pc + 1) // packed-switch-payload
                first == 0x0200 -> 2 + 4 * unit(pc + 1) // sparse-switch-payload
                first == 0x0300 -> { // fill-array-data-payload
                    val elementWidth = unit(pc + 1)
                    val size = unit(pc + 2).toLong() or (unit(pc + 3).toLong() shl 16)
                    4 + ((size * elementWidth + 1) / 2).toInt()
                }
                else -> DEX_WIDTHS[op]
            }
            // invoke-virtual/super/direct/static/interface (and /range), invoke-polymorphic: the method index is the second unit.
            if (op in 0x6E..0x72 || op in 0x74..0x78 || op == 0xFA || op == 0xFB) out += unit(pc + 1)
            pc += width
        }
        return out
    }

    private companion object {
        /** Each opcode's length in 16-bit code units, by instruction format. Unused opcodes are one unit. */
        val DEX_WIDTHS = IntArray(256) { 1 }.also { w ->
            fun set(range: IntRange, n: Int) = range.forEach { w[it] = n }
            set(0x02..0x02, 2); set(0x03..0x03, 3); set(0x05..0x05, 2); set(0x06..0x06, 3)
            set(0x08..0x08, 2); set(0x09..0x09, 3)
            set(0x13..0x13, 2); set(0x14..0x14, 3); set(0x15..0x16, 2); set(0x17..0x17, 3)
            set(0x18..0x18, 5); set(0x19..0x1A, 2); set(0x1B..0x1B, 3); set(0x1C..0x1C, 2)
            set(0x1F..0x20, 2); set(0x22..0x23, 2); set(0x24..0x26, 3)
            set(0x29..0x29, 2); set(0x2A..0x2C, 3); set(0x2D..0x3D, 2)
            set(0x44..0x6D, 2); set(0x6E..0x72, 3); set(0x74..0x78, 3)
            set(0x90..0xAF, 2); set(0xD0..0xE2, 2)
            set(0xFA..0xFB, 4); set(0xFC..0xFD, 3); set(0xFE..0xFF, 2)
        }
    }
}

/** The connected build's network client: the offline build must not define it, and the connected build must. */
val networkClientClass = "codes.godwill.themis.digest.net.AnthropicDigestClient"

/**
 * Network methods the app's own classes must not call in the offline build, and outside the
 * digest's network package (codes.godwill.themis.digest.net) in the connected build. The types
 * above already keep URLConnection, HttpURLConnection and javax.net.ssl out of the offline build;
 * these close the ways round that which reference none of them (URL.openStream, a plain socket,
 * a web view, the download manager).
 */
val networkCalls = listOf(
    "Ljava/net/URL;->openConnection",
    "Ljava/net/URL;->openStream",
    "Ljava/net/URL;->getContent",
    "Ljava/net/Socket;-><init>",
    "Ljava/net/Socket;->connect",
    "Ljava/net/DatagramSocket;-><init>",
    "Ljava/net/DatagramSocket;->connect",
    "Ljava/net/MulticastSocket;-><init>",
    "Ljava/nio/channels/SocketChannel;->open",
    "Ljava/nio/channels/DatagramChannel;->open",
    "Ljavax/net/SocketFactory;->createSocket",
    "Ljava/net/URLConnection;->*",
    "Ljava/net/HttpURLConnection;->*",
    "Ljava/net/JarURLConnection;->*",
    "Ljavax/net/ssl/HttpsURLConnection;->*",
    "Landroid/webkit/WebView;->loadUrl",
    "Landroid/webkit/WebView;->postUrl",
    "Landroid/app/DownloadManager;->enqueue",
)

/** The connected build's network package: the only classes of the app's own that may make the calls above. */
val networkPackagePrefix = "Lcodes/godwill/themis/digest/net/"

/** Network types the offline build must never reference, and libraries no build may carry (both have their own loggers). */
val networkTypes = listOf(
    "Ljava/net/URLConnection;",
    "Ljava/net/HttpURLConnection;",
    "Ljavax/net/ssl/",
    "Landroid/net/http/",
    "Lorg/apache/http/",
)
val networkLibraries = listOf("Lokhttp3/", "Lretrofit2/", "Lio/ktor/", "Lcom/anthropic/")

/*
 * The exact permissions each build may ask for. The app asks for the two SMS ones itself (the
 * release build only) and for POST_NOTIFICATIONS (both builds). The rest come from WorkManager, which runs the scans; why each is there
 * is written in src/main/AndroidManifest.xml. None of them lets the app send data anywhere. The
 * connected build alone adds INTERNET (below); the offline build must not have it.
 */
val workManagerPermissions = listOf(
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.RECEIVE_BOOT_COMPLETED",
    "android.permission.WAKE_LOCK",
)
val smsPermissions = listOf("android.permission.READ_SMS", "android.permission.RECEIVE_SMS")
/*
 * Asked for by the app itself, in both builds: posts the "what was this for?" prompts and the
 * weekly summary (a runtime permission from Android 13). A notification is local to the phone;
 * with no INTERNET permission it cannot carry anything off it. Added in phase 6, reviewed here.
 */
val notificationPermissions = listOf("android.permission.POST_NOTIFICATIONS")
/*
 * From androidx.biometric, in both builds: lets the app lock show the system's unlock prompt
 * (BiometricPrompt). A normal-level permission, granted at install with no dialog (protection
 * level "normal" in the Manifest.permission reference). It shows a system prompt and returns
 * only "unlocked" or an error code; no fingerprint or PIN ever reaches the app. Added in phase 10,
 * reviewed here. The library's other permission, USE_FINGERPRINT (deprecated in API 28), is
 * removed in src/main/AndroidManifest.xml: on Android 9 and later BiometricPrompt uses the
 * framework prompt, and minSdk is 31.
 */
val biometricPermissions = listOf("android.permission.USE_BIOMETRIC")
/*
 * "Where you paid" (wave 3, the owner's request), in both builds, used only after the owner turns
 * it on in Settings: FINE and COARSE location (runtime, asked together), BACKGROUND location
 * ("Allow all the time", granted by the owner in the system's settings, because the payment's text
 * arrives with the app closed), and FOREGROUND_SERVICE_LOCATION (normal) for the few-second
 * capture service. A fix is stored on the phone with its payment; with no INTERNET permission in
 * the offline build it cannot leave it. No Google Play services: the platform LocationManager.
 * Reviewed here.
 */
val locationPermissions = listOf(
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.ACCESS_BACKGROUND_LOCATION",
    "android.permission.FOREGROUND_SERVICE_LOCATION",
)
/*
 * The connected build only (phase 9): sends the digest payload the owner has seen and approved
 * to api.anthropic.com, the one host its network security config trusts. Reviewed here.
 */
val internetPermission = "android.permission.INTERNET"

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val isDebug = variant.buildType == "debug"
        val isConnected = variant.flavorName == "connected"
        val verify = tasks.register<VerifyMergedManifestTask>("verify${name}MergedManifest") {
            group = "verification"
            description = "Reads the final merged manifest of the ${variant.name} build and checks its permissions."
            manifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            // androidx.core declares this signature-level permission under the app's own ID and
            // asks for it, so that receivers it registers at run time are reachable from the app only.
            val ownReceiverPermission = variant.applicationId.map { "$it.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" }
            allowedPermissions.addAll(workManagerPermissions)
            allowedPermissions.addAll(notificationPermissions)
            allowedPermissions.addAll(biometricPermissions)
            allowedPermissions.addAll(locationPermissions)
            allowedPermissions.add(ownReceiverPermission)
            if (!isDebug) allowedPermissions.addAll(smsPermissions)
            // Only the connected build may open a socket, and only for the digest the owner sends.
            if (isConnected) allowedPermissions.add(internetPermission)
            mayBeDebuggable.set(isDebug)
            requiresNetworkConfig.set(isConnected)
            report.set(layout.buildDirectory.file("reports/verify${name}MergedManifest.txt"))
        }
        // Packaging waits for the manifest check, so a manifest that fails it is never packaged at all.
        tasks.matching { it.name in setOf("assemble$name", "test${name}UnitTest", "check", "package$name", "install$name", "bundle$name") }
            .configureEach { dependsOn(verify) }
        // The APK checks below delete an APK that fails them. AGP's packaging would then still count
        // as up to date, leaving no APK until a clean build, so it is out of date whenever its APK is gone.
        tasks.matching { it.name == "package$name" }.configureEach {
            outputs.upToDateWhen { task -> task.outputs.files.asFileTree.matching { include("**/*.apk") }.files.isNotEmpty() }
        }

        if (isConnected) {
            val nsc = tasks.register<VerifyNetworkSecurityConfigTask>("verify${name}NetworkSecurityConfig") {
                group = "verification"
                description = "Reads the network security config packaged in the ${variant.name} APK and checks it allows TLS to api.anthropic.com only."
                apkFolder.set(variant.artifacts.get(SingleArtifact.APK))
                report.set(layout.buildDirectory.file("reports/verify${name}NetworkSecurityConfig.txt"))
            }
            tasks.matching { it.name in setOf("assemble$name", "test${name}UnitTest", "check", "install$name", "bundle$name") }
                .configureEach { dependsOn(nsc) }
        }

        if (!isDebug) {
            val buildConfig = tasks.register<VerifyBuildConfigTask>("verify${name}BuildConfig") {
                group = "verification"
                description = "Checks the ${variant.name} build allows screenshots, reads SMS and locks by default."
                fields.set(variant.buildConfigFields.map { all -> all.mapValues { it.value.value.toString() } })
                required.set(mapOf("SECURE_WINDOW" to "false", "READS_SMS" to "true", "APP_LOCK_DEFAULT" to "true"))
                report.set(layout.buildDirectory.file("reports/verify${name}BuildConfig.txt"))
            }
            // On every build, so a debug unit-test run catches a release build that would not read SMS or lock.
            tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(buildConfig) }

            val dex = tasks.register<VerifyReleaseDexTask>("verify${name}Dex") {
                group = "verification"
                description = "Fails if the ${variant.name} DEX holds preview code, or code it must not have."
                apkFolder.set(variant.artifacts.get(SingleArtifact.APK))
                forbiddenCalls.set(networkCalls)
                callerPrefix.set("Lcodes/godwill/")
                if (isConnected) {
                    forbiddenPackages.set(listOf("codes.godwill.themis.ui.preview"))
                    forbiddenTypes.set(networkLibraries)
                    callersAllowed.set(listOf(networkPackagePrefix))
                    requiredCalls.set(listOf("Ljava/net/URL;->openConnection"))
                    requiredClasses.set(listOf(networkClientClass))
                    requiredTypes.set(listOf("Ljavax/net/ssl/HttpsURLConnection;"))
                } else {
                    forbiddenPackages.set(listOf("codes.godwill.themis.ui.preview", "codes.godwill.themis.digest.net"))
                    forbiddenTypes.set(networkTypes + networkLibraries)
                    callersAllowed.set(emptyList())
                    requiredCalls.set(emptyList())
                    requiredClasses.set(emptyList())
                    requiredTypes.set(emptyList())
                }
                report.set(layout.buildDirectory.file("reports/verify${name}Dex.txt"))
            }
            // Nothing that builds, installs or bundles this variant gets past a failing check.
            tasks.matching { it.name in setOf("assemble$name", "install$name", "bundle$name", "check") }
                .configureEach { dependsOn(dex) }
        }
    }
}
