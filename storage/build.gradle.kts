// Saves the encrypted records with Room (SQLite). Never sees a readable password.
plugins { alias(libs.plugins.android.lib); alias(libs.plugins.ksp) }

android {
    namespace = "com.itbutik.passvault.storage"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 30 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    testOptions.unitTests { isIncludeAndroidResources = true; all { it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2") } }
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    api(project(":core"))
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.ax.junit)
}
