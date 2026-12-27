import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    // The same Kotlin as the Android app: they share source files.
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.compose") version "2.4.21"
    kotlin("plugin.serialization") version "2.4.21"
    id("org.jetbrains.compose") version "1.13.0"
}

kotlin { jvmToolchain(21) }

val shared: String = providers.gradleProperty("hejje.shared").getOrElse("../app/src/main/java")

sourceSets.main {
    kotlin.srcDir(shared)
    // From the Android app only what knows nothing of Android: the sync rules, the drives, the engine's figures.
    kotlin.include(
        "com/canis/hejje/desktop/**",
        "com/canis/hejje/sync/**",
        "com/canis/hejje/domain/**",
        "com/canis/hejje/data/GithubApi.kt",
        "com/canis/hejje/data/db/Entities.kt",
        "com/canis/hejje/engine/EngineMood.kt",
        "com/canis/hejje/obd/ObdTrack.kt", "com/canis/hejje/obd/ObdRows.kt", "com/canis/hejje/obd/ObdCalibration.kt", "com/canis/hejje/obd/FuelScale.kt",
        "com/canis/hejje/obd/IntakeTrend.kt", "com/canis/hejje/obd/EngineLimits.kt", "com/canis/hejje/obd/ObdPoller.kt", "com/canis/hejje/obd/Elm.kt", "com/canis/hejje/obd/ElmSession.kt",
        "com/canis/hejje/obd/ObdHandshake.kt", "com/canis/hejje/obd/ObdAdapters.kt",
    )
    // Ask Engine belongs to the phone.
    kotlin.exclude("com/canis/hejje/domain/Sql*.kt", "com/canis/hejje/domain/Analyse*.kt", "com/canis/hejje/domain/QueryText.kt", "com/canis/hejje/domain/SavedView.kt")
}

// The tests share the app's pretend GitHub and its made-up drives; a few names of Android it needs are in `src/test`.
sourceSets.test {
    kotlin.srcDir("../app/src/test/java")
    kotlin.include("com/canis/hejje/desktop/**", "android/util/Base64.kt", "com/canis/hejje/data/BlobSha.kt", "com/canis/hejje/data/FakeGithub.kt", "com/canis/hejje/domain/DriveSim.kt", "com/canis/hejje/domain/Synthetic.kt")
}

dependencies {
    // Only the words that describe the Android app's tables; no database code comes with it.
    implementation("androidx.room:room-common-jvm:2.8.5")
    implementation(compose.desktop.linux_x64)
    implementation("org.jetbrains.compose.material3:material3:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.xerial:sqlite-jdbc:3.55.0.0")
    testImplementation("junit:junit:4.13.2")
}

compose.desktop {
    application {
        mainClass = "com.canis.hejje.desktop.MainKt"
        // The system's Java often comes without jpackage.
        javaHome = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }.get().metadata.installationPath.asFile.path
        nativeDistributions {
            targetFormats(TargetFormat.Rpm)
            packageName = "hejje-desktop"
            packageVersion = "1.0.0"
            description = "Your drives from Hejje, on the desktop"
            licenseFile.set(file("../LICENSE"))
            modules("java.sql", "java.naming", "jdk.crypto.ec")
            linux { menuGroup = "Utility"; iconFile.set(file("icon.png")) }
        }
    }
}

tasks.test {
    maxHeapSize = "1g"
    System.getProperties().filter { it.key.toString().startsWith("hejje.") }.forEach { (k, v) -> systemProperty(k.toString(), v) }
    testLogging { showStandardStreams = true }
}

/** The app with made-up drives and a pretend GitHub: nothing of yours is read or sent. */
tasks.register<JavaExec>("demo") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.canis.hejje.desktop.DemoKt"
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }
}
