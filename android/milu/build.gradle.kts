plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.melox.player"
    compileSdk = 37
    compileSdkMinor = 2
    defaultConfig { minSdk = 28 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures { compose = true }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.activity:activity-compose:1.13.0")
    api("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.media3:media3-exoplayer:1.12.0-rc01")
    implementation("androidx.media3:media3-session:1.12.0-rc01")
    implementation("com.materialkolor:material-color-utilities-android:6.1.0")
    implementation(libs.miuix.ui)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.symbols)
    implementation(libs.miuix.material)
    for (part in listOf("blur", "glass", "nav")) {
        implementation("top.yukonga.miuix.kmp:miuix-$part-android:${libs.versions.miuix.get()}")
    }
    implementation("sh.calvin.reorderable:reorderable:3.1.0")
    implementation("io.github.kyant0:taglib:1.0.6")
    implementation("com.github.promeg:tinypinyin:2.0.3")
}
