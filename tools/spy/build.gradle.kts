// A test app that misuses accessibility access. Only the cloud check installs it, to prove that it can't read Pass Vault.
plugins { alias(libs.plugins.android.app) }

android {
    namespace = "com.itbutik.passvault.spy"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { applicationId = "com.itbutik.passvault.spy"; minSdk = 30; targetSdk = 36 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
