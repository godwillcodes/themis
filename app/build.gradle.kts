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
            // Screenshots and the recent-apps preview are blocked from the first install.
            buildConfigField("boolean", "SECURE_WINDOW", "true")
            buildConfigField("boolean", "READS_SMS", "true")
            // The app lock is on from the first install; the owner can turn it off in settings.
            buildConfigField("boolean", "APP_LOCK_DEFAULT", "true")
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
}

room {
    // Committed to Git. Every schema version stays here so the next migration can be tested.
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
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
    testImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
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
        fileTree("src") { include("main/**/*.kt", "main/**/*.java", "debug/**/*.kt", "release/**/*.kt") },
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
        if (problems.isNotEmpty()) {
            throw GradleException("Merged manifest ${manifest.get().asFile.path}:\n" + problems.joinToString("\n"))
        }
        report.get().asFile.writeText("permissions: ${requested.sorted().joinToString(", ")}\n")
    }
}

// ---- The release BuildConfig ---------------------------------------------------------------------
// The release build must block screenshots and the recent-apps preview, must read SMS, and must
// start with the app lock on. Read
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

// ---- No preview code in the release DEX ------------------------------------------------------------
// Compose previews and their sample data (codes.godwill.themis.ui.preview) belong to the debug
// source set only. Reads every classes*.dex in the release APK and fails if any class in that
// package is defined there. The DEX is parsed directly (header, string, type and class tables),
// so this needs no SDK tool and runs offline. Release is not minified, so class names are kept.
abstract class VerifyReleaseDexTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val apkFolder: DirectoryProperty

    @get:Input
    abstract val forbiddenPackages: ListProperty<String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun verify() {
        val apks = apkFolder.get().asFile.walkTopDown().filter { it.isFile && it.extension == "apk" }.toList()
        if (apks.isEmpty()) throw GradleException("No release APK found to check.")
        val prefixes = forbiddenPackages.get().map { "L" + it.replace('.', '/') + "/" }
        var classes = 0
        val found = sortedSetOf<String>()
        for (apk in apks) {
            ZipFile(apk).use { zip ->
                for (entry in zip.entries().asSequence().filter { Regex("""classes\d*\.dex""").matches(it.name) }) {
                    val names = definedClasses(zip.getInputStream(entry).use { it.readBytes() })
                    classes += names.size
                    found += names.filter { name -> prefixes.any { name.startsWith(it) } }
                }
            }
        }
        if (classes == 0) throw GradleException("The release APK defines no classes; the DEX check read nothing.")
        if (found.isNotEmpty()) {
            throw GradleException("Preview code in the release DEX:\n" + found.joinToString("\n"))
        }
        report.get().asFile.writeText("$classes classes checked, none in ${forbiddenPackages.get().joinToString(", ")}\n")
    }

    /** The descriptors of the classes a DEX file defines, such as "Lcodes/godwill/themis/MainActivity;". */
    private fun definedClasses(dex: ByteArray): List<String> {
        val buffer = ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN)
        if (dex.size < 0x70 || String(dex, 0, 4, Charsets.US_ASCII) != "dex\n") throw GradleException("Not a DEX file.")
        val stringIdsOff = buffer.getInt(0x3C)
        val typeIdsOff = buffer.getInt(0x44)
        val classDefsSize = buffer.getInt(0x60)
        val classDefsOff = buffer.getInt(0x64)
        fun string(index: Int): String {
            var at = buffer.getInt(stringIdsOff + 4 * index)
            while (dex[at].toInt() and 0x80 != 0) at++ // the ULEB128 length
            at++
            val end = generateSequence(at) { it + 1 }.first { dex[it].toInt() == 0 }
            return String(dex, at, end - at, Charsets.UTF_8) // descriptors are ASCII here
        }
        return (0 until classDefsSize).map { i ->
            val typeIndex = buffer.getInt(classDefsOff + 32 * i)
            string(buffer.getInt(typeIdsOff + 4 * typeIndex))
        }
    }
}

/*
 * The exact permissions each build may ask for. The app asks for the two SMS ones itself (the
 * release build only) and for POST_NOTIFICATIONS (both builds). The rest come from WorkManager, which runs the scans; why each is there
 * is written in src/main/AndroidManifest.xml. None of them lets the app send data anywhere.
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

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val isDebug = variant.buildType == "debug"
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
            allowedPermissions.add(ownReceiverPermission)
            if (!isDebug) allowedPermissions.addAll(smsPermissions)
            mayBeDebuggable.set(isDebug)
            report.set(layout.buildDirectory.file("reports/verify${name}MergedManifest.txt"))
        }
        tasks.matching { it.name == "assemble$name" || it.name == "test${name}UnitTest" || it.name == "check" }
            .configureEach { dependsOn(verify) }

        if (!isDebug) {
            val buildConfig = tasks.register<VerifyBuildConfigTask>("verify${name}BuildConfig") {
                group = "verification"
                description = "Checks the ${variant.name} build blocks screenshots, reads SMS and locks by default."
                fields.set(variant.buildConfigFields.map { all -> all.mapValues { it.value.value.toString() } })
                required.set(mapOf("SECURE_WINDOW" to "true", "READS_SMS" to "true", "APP_LOCK_DEFAULT" to "true"))
                report.set(layout.buildDirectory.file("reports/verify${name}BuildConfig.txt"))
            }
            // On every build, so a debug unit-test run catches a release build that would allow screenshots.
            tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(buildConfig) }

            val dex = tasks.register<VerifyReleaseDexTask>("verify${name}Dex") {
                group = "verification"
                description = "Fails if preview code is in the ${variant.name} DEX."
                apkFolder.set(variant.artifacts.get(SingleArtifact.APK))
                forbiddenPackages.set(listOf("codes.godwill.themis.ui.preview"))
                report.set(layout.buildDirectory.file("reports/verify${name}Dex.txt"))
            }
            tasks.matching { it.name == "assemble$name" }.configureEach { finalizedBy(dex) }
            tasks.matching { it.name == "check" }.configureEach { dependsOn(dex) }
        }
    }
}
