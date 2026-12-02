plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Kopiuje zbudowany szablon paczki ikon do assets aplikacji
abstract class CopyPackTask : DefaultTask() {
    @get:InputDirectory abstract val apkDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val apk = apkDir.get().asFile.walk().first { it.isFile && it.extension == "apk" }
        val out = outputDir.get().asFile
        out.mkdirs()
        apk.copyTo(out.resolve("pack_template.apk"), overwrite = true)
    }
}

val copyPackTemplate = tasks.register<CopyPackTask>("copyPackTemplate") {
    dependsOn(":pack:assembleDebug")
    apkDir.set(project(":pack").layout.buildDirectory.dir("outputs/apk/debug"))
}

android {
    namespace = "pl.iconchanger"
    compileSdk = 35

    defaultConfig {
        applicationId = "pl.iconchanger"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "2.0"
    }

    signingConfigs {
        create("shared") {
            storeFile = rootProject.file("keystore/iconchanger.jks")
            storePassword = "iconchanger"
            keyAlias = "iconchanger"
            keyPassword = "iconchanger"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    androidResources {
        noCompress += "apk"
    }
    packaging {
        resources.excludes += setOf("META-INF/*.version", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyPackTemplate, CopyPackTask::outputDir)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.android.tools.build:apksig:8.7.3")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
