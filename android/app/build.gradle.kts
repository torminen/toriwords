import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "com.toriwords.app"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.toriwords.app"
        minSdk = 31
        targetSdk = 37
        // The release workflow passes -PappVersion=X.Y.Z from the android-vX.Y.Z tag; gradle.properties holds the default.
        val version = providers.gradleProperty("appVersion").get()
        val (major, minor, patch) = version.split(".").map(String::toInt)
        require(minor < 100 && patch < 100) { "appVersion $version: minor and patch must be below 100" }
        versionCode = major * 10000 + minor * 100 + patch
        versionName = version
    }
    signingConfigs {
        // From GitHub Secrets in .github/workflows/android-release.yml. Without them the release build fails.
        create("release") {
            storeFile = System.getenv("TORIWORDS_KEYSTORE")?.let(::file)
            storePassword = System.getenv("TORIWORDS_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("TORIWORDS_KEY_ALIAS")
            keyPassword = storePassword
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs["release"]
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

tasks.withType<Test>().configureEach {
    maxHeapSize = "2g" // Robolectric + Compose keep ~400-500 MB live; Gradle's default 512 MB ran out (#77)
    val sample = rootProject.layout.projectDirectory.file("../ios/Resources/dictionary-sample.sqlite")
    inputs.file(sample).withPropertyName("sample").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("sampleDictionary", sample.asFile.absolutePath)
}

dependencies {
    implementation(project(":sync"))
    implementation(project(":dictionary"))
    implementation(project(":enrichment"))
    implementation(libs.play.services.base)
    implementation(project(":designsystem"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.appcompat)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.navigation3.runtime)
    implementation(libs.navigation3.ui)
    implementation(libs.lifecycle.viewmodel.navigation3)
    implementation(libs.work.runtime)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    implementation(libs.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.lifecycle.process)
    implementation(libs.okhttp)
    implementation(libs.profileinstaller)
    baselineProfile(project(":baselineprofile"))

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.espresso.core) // ui-test pulls 3.5, which fails on the current Robolectric SDK
    testImplementation(libs.sqlite.bundled.jvm)
    debugImplementation(libs.compose.ui.test.manifest)
}

/**
 * Packs the dictionary as `assets/dictionary/dictionary.sqlite` + `manifest.json` ({sha256, size}) in a generated assets
 * dir (capture-and-enrichment.md §Delivery). The full file comes from `tools/dictionary/fetch.sh`
 * (`ios/Resources/dictionary.sqlite`); without it debug builds use the committed sample and release builds fail.
 */
abstract class DictionaryAssets : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val source: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun pack() {
        val src = source.get().asFile
        val dir = outputDir.get().dir("dictionary").asFile
        dir.deleteRecursively()
        dir.mkdirs()
        src.copyTo(dir.resolve("dictionary.sqlite"))
        val sha = MessageDigest.getInstance("SHA-256").let { md ->
            src.inputStream().use { input ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }
        dir.resolve("manifest.json").writeText("""{"sha256":"$sha","size":${src.length()}}""")
    }
}

androidComponents {
    onVariants { variant ->
        val resources = rootProject.layout.projectDirectory.dir("../ios/Resources")
        val full = resources.file("dictionary.sqlite")
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val task = tasks.register<DictionaryAssets>("generate${name}DictionaryAssets") {
            if (full.asFile.exists()) {
                source.set(full)
            } else if (variant.buildType == "release") {
                doFirst { throw GradleException("Release builds need the full dictionary: run tools/dictionary/fetch.sh") }
                source.set(resources.file("dictionary-sample.sqlite"))
            } else {
                source.set(resources.file("dictionary-sample.sqlite"))
            }
        }
        variant.sources.assets?.addGeneratedSourceDirectory(task, DictionaryAssets::outputDir)
    }
}
