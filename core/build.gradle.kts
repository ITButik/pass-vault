import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Encryption and vault rules. Plain Kotlin: no Android code, so everything here is unit-tested.
plugins { alias(libs.plugins.kotlin.jvm) }

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(libs.bouncycastle)
    testImplementation(libs.junit)
}
tasks.test { maxHeapSize = "1g" }
