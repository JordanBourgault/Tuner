plugins { kotlin("multiplatform") version "2.4.10" }
val eng = "../clav/repo/shared/src"
kotlin {
    jvm()
    sourceSets {
        commonMain { kotlin.srcDir("$eng/commonMain/kotlin"); dependencies { implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0") } }
        commonTest { kotlin.srcDir("$eng/commonTest/kotlin"); dependencies { implementation(kotlin("test")) } }
    }
}
tasks.withType<Test> { testLogging { showStandardStreams = true; events("failed") }; ignoreFailures = true; maxParallelForks = 6; maxHeapSize = "1g" }
