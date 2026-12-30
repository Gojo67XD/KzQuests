plugins {
    java
}

group = "dev.kz"
version = "1.1.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.extendedclip.com/content/repositories/placeholderapi/")
}

sourceSets {
    create("selftest") {
        compileClasspath += sourceSets.main.get().output
        runtimeClasspath += sourceSets.main.get().output
    }
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.8-R0.1-SNAPSHOT")
    compileOnly("me.clip:placeholderapi:2.11.6")
    // MythicMobs is accessed by reflection (hook/MythicHook.java), so no jar is needed to build.
    "selftestRuntimeOnly"("org.xerial:sqlite-jdbc:3.49.1.0")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
}

tasks.register<JavaExec>("selfTest") {
    group = "verification"
    description = "Server-free checks of the quest logic and SQLite storage"
    classpath = sourceSets["selftest"].runtimeClasspath
    mainClass.set("dev.kz.quests.core.SelfTest")
}
