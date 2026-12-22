import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

plugins { id("com.android.application"); id("org.jetbrains.kotlin.plugin.compose") }
// The version counts the commits, so it goes up by itself with every one. A build with changes that are not committed
// yet carries a + and the time of the latest change. Asked anew at every build: Gradle would otherwise go on using
// an old answer, and two builds that differ would look alike.
abstract class Version : ValueSource<String, ValueSourceParameters.None> {
    private fun git(vararg args: String) = ProcessBuilder("git", *args).redirectError(ProcessBuilder.Redirect.DISCARD).start().run { inputStream.bufferedReader().readText().also { waitFor() }.trim() }
    override fun obtain(): String {
        val commits = git("rev-list", "--count", "HEAD").toIntOrNull() ?: 1
        val root = File(git("rev-parse", "--show-toplevel"))
        val changed = (git("-C", root.path, "diff", "--name-only", "HEAD").lines() + git("-C", root.path, "ls-files", "--others", "--exclude-standard").lines()).filter { it.isNotBlank() }
        if (changed.isEmpty()) return "0.$commits"
        val latest = changed.maxOf { File(root, it).lastModified() }.takeIf { it > 0 } ?: System.currentTimeMillis()
        return "0.$commits+ (" + SimpleDateFormat("d MMM HH:mm:ss", Locale.US).format(Date(latest)) + ")"
    }
}
val version: String = providers.of(Version::class) {}.get()
val commits = version.removePrefix("0.").takeWhile { it.isDigit() }.toInt()

android {
    namespace = "tuner.app"
    compileSdk = 37
    defaultConfig { applicationId = "tuner.piano"; minSdk = 26; targetSdk = 37; versionCode = commits; versionName = version }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric reaches into these on Java 17 and later
        unitTests.all { it.jvmArgs("--add-opens=java.base/java.io=ALL-UNNAMED", "--add-opens=java.base/java.lang=ALL-UNNAMED", "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED"); it.maxHeapSize = "2g"; it.maxParallelForks = 2 }
    }
}
dependencies {
    implementation(project(":core"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation(platform("androidx.compose:compose-bom:2026.08.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    testImplementation(platform("androidx.compose:compose-bom:2026.08.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("junit:junit:4.13.2")
}
