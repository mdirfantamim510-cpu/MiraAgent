plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.example.mira"
    compileSdk = 35
    defaultConfig { applicationId = "com.example.mira"; minSdk = 28; targetSdk = 35; versionCode = 1; versionName = "0.2"; ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(files("libs/sherpa.aar"))
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.7.0")
}
