plugins { id("com.android.application") }
if (file("google-services.json").exists()) { apply(plugin = "com.google.gms.google-services") }
android {
 namespace = "dev.logit.app"
 compileSdk = 36
 sourceSets.getByName("main").assets.srcDir("../../next/public/wrapped-audio")
 defaultConfig { applicationId = "com.romeiro.logit"; minSdk = 26; targetSdk = 36; versionCode = 30; versionName = "0.9.0"; testInstrumentationRunner = "dev.logit.app.UpdateNotificationDeviceTest" }
 if (providers.gradleProperty("logitDeviceTest").orNull == "true") {
  buildTypes.getByName("debug").applicationIdSuffix = ".qa"
  sourceSets.getByName("debug").apply {
   manifest.srcFile("src/deviceTest/AndroidManifest.xml")
   res.srcDir("src/deviceTest/res")
  }
 }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
dependencies {
 implementation(platform("com.google.firebase:firebase-bom:34.7.0"))
 implementation("com.google.firebase:firebase-auth")
 implementation("com.google.firebase:firebase-firestore")
 implementation("com.google.android.gms:play-services-auth:21.4.0")
 implementation("androidx.work:work-runtime:2.10.1")
 implementation("androidx.core:core-splashscreen:1.2.0")
 implementation("androidx.health.connect:connect-client:1.1.0")
 implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
 testImplementation("junit:junit:4.13.2")
}
