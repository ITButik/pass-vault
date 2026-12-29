plugins { alias(libs.plugins.android.app); alias(libs.plugins.kotlin.compose) }

val buildNumber = System.getenv("BUILD_NUMBER")?.toInt() ?: 1

android {
    namespace = "com.itbutik.passvault"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "com.itbutik.passvault" // Permanent. Never change it.
        minSdk = 30
        targetSdk = 36
        versionCode = buildNumber
        versionName = System.getenv("APP_VERSION_NAME") ?: "0.1.$buildNumber"
        buildConfigField("String", "BUILD_DATE", "\"${System.getenv("BUILD_DATE") ?: "local"}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        // The fixed test key comes from GitHub Secrets and is never committed.
        create("testKey") {
            System.getenv("TEST_KEYSTORE_PATH")?.let {
                storeFile = file(it)
                storePassword = System.getenv("TEST_KEYSTORE_PASSWORD")
                keyAlias = "passvault-test"
                keyPassword = System.getenv("TEST_KEYSTORE_PASSWORD")
            }
        }
    }
    signingConfigs {
        // The permanent key of the real app. It comes from GitHub Secrets, only in the release workflow.
        create("releaseKey") {
            System.getenv("RELEASE_KEYSTORE_PATH")?.let {
                storeFile = file(it)
                storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
                keyAlias = "passvault"
                keyPassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
            }
        }
    }
    flavorDimensions += "channel"
    productFlavors {
        // Test builds install beside the real app and have the hidden test tools.
        create("staging") {
            dimension = "channel"
            applicationIdSuffix = ".test"
            buildConfigField("boolean", "TEST_TOOLS", "true")
            resValue("string", "app_name", "Pass Vault Test")
            signingConfig = signingConfigs.getByName(if (System.getenv("TEST_KEYSTORE_PATH") != null) "testKey" else "debug")
        }
        create("live") {
            dimension = "channel"
            buildConfigField("boolean", "TEST_TOOLS", "false")
            resValue("string", "app_name", "Pass Vault")
            if (System.getenv("RELEASE_KEYSTORE_PATH") != null) signingConfig = signingConfigs.getByName("releaseKey")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    buildFeatures { compose = true; buildConfig = true; resValues = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    testOptions.unitTests { isIncludeAndroidResources = true; all { it.maxHeapSize = "2g"; it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2") } }
    packaging.resources.excludes += setOf("META-INF/**", "org/bouncycastle/**")
    dependenciesInfo { includeInApk = false }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":storage"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.activity.compose)
    implementation(libs.fragment)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.process)
    implementation(libs.biometric)
    implementation(libs.coroutines)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.ax.junit)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.test)
    debugImplementation(libs.compose.test.manifest)
}
