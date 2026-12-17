plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    // The desktop window (the same Material 3 look as the phone app).
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    application
}

kotlin { jvmToolchain(17) }

application {
    mainClass.set("dev.pocketcode.bridge.MainKt")
    applicationName = "pocketcode"
}

// Compose Multiplatform's runtime artifacts are empty redirects to AndroidX's with the same file names, which would
// collide in the bridge's lib folder: use AndroidX's directly.
configurations.all {
    resolutionStrategy.dependencySubstitution {
        listOf("runtime", "runtime-saveable").forEach { name ->
            substitute(module("org.jetbrains.compose.runtime:$name")).using(module("androidx.compose.runtime:$name:1.13.0"))
            substitute(module("org.jetbrains.compose.runtime:$name-desktop")).using(module("androidx.compose.runtime:$name-desktop:1.13.0"))
        }
    }
}

dependencies {
    implementation(project(":protocol"))
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.network.tls.certificates)
    implementation(libs.ktor.server.websockets)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.websockets)
    implementation(libs.zxing.core)
    implementation(libs.jmdns)
    implementation(libs.pty4j) // the bridge's own terminal when OpenCode isn't there
    implementation(libs.sqlite.jdbc) // reading the Cursor app's chats
    implementation(libs.logback)
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.lucide.cmp)
    testImplementation(libs.junit)
}

/**
 * `gradlew :bridge:jpackage` → build/jpackage/pocketcode/: a self-contained bridge with its own trimmed Java runtime,
 * so the computer only needs OpenCode. Run bin/pocketcode (pocketcode.exe on Windows).
 */
val jpackage by tasks.registering(Exec::class) {
    group = "distribution"
    description = "Builds a standalone pocketcode executable with a bundled Java runtime."
    dependsOn(tasks.installDist)
    val lib = layout.buildDirectory.dir("install/pocketcode/lib")
    val out = layout.buildDirectory.dir("jpackage")
    val jdk = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(17)) }.map { it.metadata.installationPath }
    val windows = System.getProperty("os.name").startsWith("Windows")
    val mac = System.getProperty("os.name").startsWith("Mac")
    // Made by scripts/make_icon.py.
    val icon = layout.projectDirectory.file("packaging/pocketcode." + if (windows) "ico" else if (mac) "icns" else "png").asFile.path
    val cli = layout.buildDirectory.file("pocketcode-cli.properties")
    inputs.dir(lib)
    outputs.dir(out)
    doFirst {
        out.get().asFile.deleteRecursively() // jpackage refuses to overwrite
        executable = jdk.get().file(if (windows) "bin/jpackage.exe" else "bin/jpackage").asFile.path
        args(
            // macOS won't take a version starting with 0.
            // The app opens its window with no console: it's what a double-click or a menu entry starts.
            "--type", "app-image", "--name", "PocketCode", "--app-version", if (mac) "1.0.0" else "0.1.0",
            "--icon", icon, "--vendor", "PocketCode",
            "--input", lib.get().asFile.path, "--main-jar", "bridge.jar", "--main-class", "dev.pocketcode.bridge.MainKt",
            "--dest", out.get().asFile.path,
            // From jdeps, plus EC crypto for TLS, XML for logback's config, the desktop window (java.desktop, prefs,
            // accessibility), java.net.http for downloading the tunnel and java.sql for reading the Cursor app's chats.
            "--add-modules", "java.base,java.instrument,java.logging,java.management,java.naming,jdk.jfr,jdk.unsupported,jdk.crypto.ec,java.xml," +
                "java.desktop,java.prefs,jdk.accessibility,java.net.http,java.datatransfer,java.sql",
            "--jlink-options", "--strip-debug --no-man-pages --no-header-files",
        )
        // Windows hides a console app's output in a GUI app: terminal use gets its own launcher with a console.
        if (windows) {
            cli.get().asFile.writeText("win-console=true\n")
            args("--add-launcher", "pocketcode-cli=" + cli.get().asFile.path)
        }
    }
}


// The phone app's text font, so the window looks like the app (one copy, in the app's res/font).
tasks.processResources { from("../app/src/main/res/font") { include("plus_jakarta_sans.ttf", "geist_mono.ttf"); into("fonts") } }
