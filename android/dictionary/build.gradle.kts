plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.toriwords.dictionary"
    compileSdk = 37
    defaultConfig { minSdk = 31 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    api(project(":core"))
    implementation(libs.sqlite.bundled)

    testImplementation(libs.junit4)
    testImplementation(libs.sqlite.bundled.jvm)
}

// The committed sample dictionary and the shared fixtures are read in place.
tasks.withType<Test>().configureEach {
    val repo = rootProject.layout.projectDirectory.dir("..")
    inputs.file(repo.file("ios/Resources/dictionary-sample.sqlite")).withPropertyName("sample").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(repo.dir("fixtures/normalization")).withPropertyName("fixtures").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("sampleDictionary", repo.file("ios/Resources/dictionary-sample.sqlite").asFile.absolutePath)
    systemProperty("fixturesDir", repo.dir("fixtures").asFile.absolutePath)
}
