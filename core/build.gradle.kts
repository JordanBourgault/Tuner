import org.jetbrains.kotlin.gradle.dsl.JvmTarget
plugins { id("org.jetbrains.kotlin.jvm"); id("org.jetbrains.kotlin.plugin.serialization") }
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
dependencies {
    implementation(project(":engine"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    testImplementation(kotlin("test-junit"))
}
tasks.test { maxParallelForks = 4; maxHeapSize = "1g" }

// Plays a debug recording through the code as it is now: ./gradlew :core:replay -Ptake=takes/20260101-120000
tasks.register<JavaExec>("replay") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "tuner.ReplayKt"
    args(rootDir.resolve(providers.gradleProperty("take").getOrElse("takes")).path)
}

// The same as a table with a line for every piece of sound, for analysis elsewhere.
tasks.register<JavaExec>("track") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "tuner.TrackKt"
    args(rootDir.resolve(providers.gradleProperty("take").getOrElse("takes")).path)
}
