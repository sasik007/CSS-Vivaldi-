import java.util.Base64

// Szablon paczki ikon "Moje ikony". Aplikacja IconChanger podmienia w nim
// pliki slot_XXX.png oraz appfilter.xml / drawable.xml bezpośrednio na telefonie.
plugins {
    id("com.android.application")
}

abstract class GenSlotsTask : DefaultTask() {
    @get:Input abstract val count: Property<Int>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val dir = outputDir.get().asFile.resolve("drawable-nodpi")
        dir.deleteRecursively()
        dir.mkdirs()
        // 1x1 przezroczysty PNG – zastępowany przez wybraną ikonę
        val png = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg=="
        )
        for (i in 0 until count.get()) dir.resolve("slot_%03d.png".format(i)).writeBytes(png)
    }
}

val genSlots = tasks.register<GenSlotsTask>("genSlots") {
    count.set(300)
}

android {
    namespace = "pl.iconchanger.mypack"
    compileSdk = 35

    defaultConfig {
        applicationId = "pl.iconchanger.mypack"
        minSdk = 26
        targetSdk = 28
        versionCode = 1
        versionName = "1.0"
    }
    buildTypes {
        debug {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.res?.addGeneratedSourceDirectory(genSlots, GenSlotsTask::outputDir)
    }
}
