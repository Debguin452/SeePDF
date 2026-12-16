plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.debguin452.seepdf"
    compileSdk = 34
    defaultConfig {
        applicationId = "io.github.debguin452.seepdf"
        minSdk = 29
        targetSdk = 34
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 1
        versionName = System.getenv("GITHUB_REF_NAME") ?.takeIf { it.startsWith("v") }?.drop(1) ?: "1.2.1"
    }
    signingConfigs {
        create("release") {
            System.getenv("KEYSTORE_FILE")?.let {
                storeFile = file(it)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = "seepdf"
                keyPassword = System.getenv("KEYSTORE_PASSWORD")
            }
        }
    }
    buildTypes { release { signingConfig = signingConfigs.getByName("release") } }
    packaging { resources.excludes += "META-INF/versions/**" }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("legal"))
    lint { checkReleaseBuilds = false }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
}

val copyLicense by tasks.registering(Copy::class) {
    from(rootProject.file("../LICENSE"), rootProject.file("../THIRD_PARTY_NOTICES.txt"))
    into(layout.buildDirectory.dir("legal"))
}
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach { dependsOn(copyLicense) }
