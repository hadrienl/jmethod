plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

/** Dossier partagé avec iOS : script d’automatisation de la page officielle. */
val sharedDir: Directory = rootProject.layout.projectDirectory.dir("../../native/shared")

/** Copie au build les seuls scripts partagés utiles à l’APK (aucune copie versionnée). */
abstract class SharedScriptTask : DefaultTask() {
    @get:InputFiles abstract val scripts: ConfigurableFileCollection
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        scripts.forEach { it.copyTo(File(out, it.name), overwrite = true) }
    }
}

// Page officielle (formulaire, QR) et connexion par l’ENT (`ent-login.md`).
val sharedScript = tasks.register<SharedScriptTask>("sharedPronoteAutomation") {
    scripts.from(sharedDir.file("PronoteAutomation.js"), sharedDir.file("PronoteEntHook.js"))
    outputDir.set(layout.buildDirectory.dir("generated/sharedAssets"))
}

android {
    namespace = "fr.jmethod.app"
    sourceSets.getByName("main").res.srcDir(sharedDir.dir("sound-assets"))
    compileSdk = 36
    defaultConfig {
        applicationId = "fr.jmethod.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    buildFeatures {
        compose = true
        buildConfig = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(sharedScript, SharedScriptTask::outputDir)
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    // Modèle, logique, protocole Pronote et écrans Compose communs avec l’app ordinateur.
    implementation(project(":shared"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.webkit)
    // Liens du cahier de textes : Custom Tabs (navigateur intégré), jamais une WebView de l’app.
    implementation(libs.androidx.browser)
    implementation(libs.androidx.work.runtime)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.zxing.core)
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    debugImplementation(libs.compose.ui.tooling)
}
