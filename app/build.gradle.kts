import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// La chiave di rilascio sta fuori dal progetto: keystore.properties (escluso da git) dice dov'è e con che password si apre.
// Senza quel file si firma con la chiave di debug.
val releaseKey = rootProject.file("keystore.properties").takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

android {
    namespace = "app.dgallery"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.dgallery"
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 15
        versionName = "4.6.0"
    }

    signingConfigs {
        if (releaseKey != null) create("release") {
            storeFile = file(releaseKey.getProperty("storeFile"))
            storePassword = releaseKey.getProperty("storePassword")
            keyAlias = releaseKey.getProperty("keyAlias")
            keyPassword = releaseKey.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    // L'elenco dei luoghi è lo stesso del server.
    sourceSets["main"].assets.srcDir("../PWA/shared/luoghi")
    // ONNX Runtime pesa 25-45 MB per architettura: compresso nell'APK, e senza x86 a 32 bit che nessun telefono usa più.
    packaging.jniLibs {
        useLegacyPackaging = true
        excludes += "lib/x86/**"
    }
}

dependencies {
    implementation("androidx.media3:media3-transformer:1.8.0")
    implementation("androidx.media3:media3-effect:1.8.0")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.09.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    // Quello portato da Compose non parte su Android 17.
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    implementation(platform("androidx.compose:compose-bom:2025.09.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    // Miniature di foto e fotogrammi dei video, con cache in memoria e su disco.
    implementation("io.coil-kt.coil3:coil-compose:3.3.0")
    implementation("io.coil-kt.coil3:coil-video:3.3.0")
    // Miniature e anteprime di ciò che sta solo sul NAS, con la stessa cache.
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.3.0")
    // Backup sul NAS anche ad app chiusa.
    implementation("androidx.work:work-runtime:2.10.5")
    // Volti e animali, riconosciuti sul telefono coi modelli in assets/models.
    // Non aggiornare senza controllare: la 1.32.0 contiene una telemetria che parte da sola all'avvio dell'app.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.23.0")
    // Testo nelle foto, letto sul telefono: il modello sta nell'APK. Manderebbe a Google statistiche d'uso: vedi AndroidManifest.xml.
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
