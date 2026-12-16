plugins {
    kotlin("jvm")
    application
}

dependencies {
    implementation(project(":domain"))
    implementation(project(":application"))
    implementation(project(":protocol"))
    implementation(project(":persistence"))
    implementation(project(":security"))
    implementation(project(":sync"))
    implementation(project(":agent"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("app.cash.sqldelight:sqlite-driver:2.0.2")
}

application {
    mainClass.set("sotaos.api.cli.MainKt")
}

// CLI and bounded JDK HTTPS pilot host; no general web framework is needed yet.

// Keep the package check independent of Kotest/JUnit and out of the shipped CLI.
val packagedSmoke by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output + configurations.compileClasspath.get()
}

val compilePackagedSmoke = tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compilePackagedSmokeKotlin")

val packagedSmokeJava = javaToolchains.launcherFor {
    languageVersion.set(JavaLanguageVersion.of(21))
}

tasks.register<Exec>("p08PackagedAdmissionSmoke") {
    group = "verification"
    description = "Verify signed P08 CLI evidence without replacing separate local admission"
    dependsOn(tasks.named("installDist"), compilePackagedSmoke)
    commandLine(
        "python3", "-I", rootProject.file("scripts/p08-packaged-admission-smoke.py"),
        layout.buildDirectory.file("install/api/bin/api").get().asFile,
        packagedSmokeJava.get().executablePath.asFile,
        compilePackagedSmoke.get().destinationDirectory.get().asFile
    )
}
