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

val packagedSmokeJava = javaToolchains.launcherFor {
    languageVersion.set(JavaLanguageVersion.of(21))
}

tasks.register<Exec>("p08PackagedAdmissionSmoke") {
    group = "verification"
    description = "Verify signed P08 CLI evidence without replacing separate local admission"
    dependsOn(tasks.named("installDist"), tasks.named("testClasses"))
    commandLine(
        "python3", "-I", rootProject.file("scripts/p08-packaged-admission-smoke.py"),
        layout.buildDirectory.file("install/api/bin/api").get().asFile,
        packagedSmokeJava.get().executablePath.asFile,
        layout.buildDirectory.dir("classes/kotlin/test").get().asFile
    )
}
