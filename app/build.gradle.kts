plugins {
    alias(libs.plugins.pvot.android.application)
    alias(libs.plugins.pvot.android.compose)
    alias(libs.plugins.pvot.hilt)
    alias(libs.plugins.dependency.guard)
}

dependencyGuard { configuration("releaseRuntimeClasspath") { tree = true } }

// The baselines record PvotLib from Maven; a source build in PvotLib/ resolves differently.
val pvotLibFromSource = rootProject.file("PvotLib/settings.gradle.kts").exists()

tasks
    .matching { it.name.startsWith("dependencyGuard") || it.name.startsWith("dependencyTreeDiff") }
    .configureEach { enabled = !pvotLibFromSource }

val computedVersionCode = rootProject.extra["computedVersionCode"] as Int
val computedVersionName = rootProject.extra["computedVersionName"] as String

android {
    namespace = "org.prauga.documents"

    defaultConfig {
        applicationId = "org.prauga.documents"
        versionCode = computedVersionCode
        versionName = computedVersionName
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    testOptions {
        unitTests {
            all {
                // Robolectric reaches into FileDescriptor internals that newer JDKs keep closed.
                it.jvmArgs("--add-opens=java.base/jdk.internal.access=ALL-UNNAMED")
            }
        }
    }
    buildFeatures {
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.viewmodel.savedstate)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.pdfium.android)
    implementation(libs.timber)

    implementation(libs.pvot.design.system)
    implementation(libs.pvot.core.ui)

    implementation(libs.androidx.compose.material3)
    testImplementation(libs.robolectric)
}
