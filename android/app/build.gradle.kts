import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// FastAPI adresinin TEK yapılandırma noktası: proje kökündeki local.properties (git'e girmez).
//   safezone.apiBaseUrl.emulator=http://10.0.2.2:8000/        (emülatör → bilgisayar; değişmez)
//   safezone.apiBaseUrl.device=http://192.168.1.101:8000/     (fiziksel telefon → bilgisayarın Wi-Fi IP'si)
// Uygulama çalışırken emülatörde mi telefonda mı olduğunu anlar ve ilgili adresi kullanır (ApiConfig).
val localProperties: Properties = Properties().apply {
    providers.fileContents(rootProject.layout.projectDirectory.file("local.properties"))
        .asText.orNull?.let { load(it.reader()) }
}
fun localProp(key: String, default: String = ""): String = localProperties.getProperty(key, default).trim()

val apiBaseUrlEmulator = localProp("safezone.apiBaseUrl.emulator", "http://10.0.2.2:8000/")
val apiBaseUrlDevice = localProp("safezone.apiBaseUrl.device")

// Sensör PC köprüsü (ble_bridge.py) adresi — SADECE debug derlemede. Emülatörde gerçek BLE yok;
// bilgisayar ESP32'ye Bluetooth ile bağlanıp paketleri bu adrese iletir. 10.0.2.2 = emülatörden bilgisayar.
//   safezone.sensorBridge=10.0.2.2:8765
val sensorBridge = localProp("safezone.sensorBridge", "10.0.2.2:8765")

android {
    namespace = "com.example.myapplication"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.myapplication"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "API_BASE_URL_EMULATOR", "\"$apiBaseUrlEmulator\"")
        buildConfigField("String", "API_BASE_URL_DEVICE", "\"$apiBaseUrlDevice\"")
    }

    buildTypes {
        debug {
            buildConfigField("String", "SENSOR_BRIDGE_ADDRESS", "\"$sensorBridge\"")
        }
        release {
            // Yayın derlemesinde köprü yok: sensör verisi sadece telefonun Bluetooth'undan gelir.
            buildConfigField("String", "SENSOR_BRIDGE_ADDRESS", "\"\"")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    testOptions {
        // android.util.Log gibi çağrılar JVM birim testlerinde hata yerine varsayılan değer döndürsün.
        unitTests.isReturnDefaultValues = true
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.play.services.location)
    implementation(libs.maplibre.android.sdk)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}