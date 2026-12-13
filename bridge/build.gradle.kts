plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin { jvmToolchain(17) }

application {
    mainClass.set("dev.pocketcode.bridge.MainKt")
    applicationName = "pocketcode"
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
    implementation(libs.logback)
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
    val icon = layout.projectDirectory.file("packaging/pocketcode.ico").asFile.path // made by scripts/make_icon.py
    inputs.dir(lib)
    outputs.dir(out)
    doFirst {
        out.get().asFile.deleteRecursively() // jpackage refuses to overwrite
        executable = jdk.get().file(if (windows) "bin/jpackage.exe" else "bin/jpackage").asFile.path
        args(
            "--type", "app-image", "--name", "pocketcode", "--app-version", "0.1.0",
            "--input", lib.get().asFile.path, "--main-jar", "bridge.jar", "--main-class", "dev.pocketcode.bridge.MainKt",
            "--dest", out.get().asFile.path,
            // From jdeps (minus java.desktop: the QR file is SVG), plus EC crypto for TLS and XML for logback's config.
            "--add-modules", "java.base,java.instrument,java.logging,java.management,java.naming,jdk.jfr,jdk.unsupported,jdk.crypto.ec,java.xml",
            "--jlink-options", "--strip-debug --no-man-pages --no-header-files",
        )
        if (windows) args("--win-console", "--icon", icon)
    }
}
