import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure Kotlin: the correction math, the rules, the CIFP reader and the chart reader.
// Everything here runs and is tested on the desktop JVM; the Android app only adds UI and I/O.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    // Desktop PDF reader for tests only; the app uses the Android port of the same library.
    testImplementation("org.apache.pdfbox:pdfbox:2.0.32")
}

// Opt-in sweep over a folder of charts: ./gradlew :core:test --tests '*ChartSweep*' -Dsweep.dir=...
tasks.withType<Test>().configureEach {
    System.getProperty("sweep.dir")?.let { systemProperty("sweep.dir", it) }
    // The web version's parity check (web/test/parity.mjs) reads what WebReference writes.
    System.getProperty("web.reference")?.let { systemProperty("web.reference", it) }
    System.getProperty("web.glyphs")?.let { systemProperty("web.glyphs", it) }
    System.getProperty("cenor.volume")?.let { systemProperty("cenor.volume", it) }
    System.getProperty("cenor.mins")?.let { systemProperty("cenor.mins", it) }
    System.getProperty("cenor.page")?.let { systemProperty("cenor.page", it) }
    System.getProperty("cenor.words")?.let { systemProperty("cenor.words", it) }
    System.getProperty("cenor.glyphs")?.let { systemProperty("cenor.glyphs", it) }
    System.getProperty("cenor.debug")?.let { systemProperty("cenor.debug", it) }
}
