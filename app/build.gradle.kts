plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "cc.sshshssh.halo"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"
    defaultConfig {
        applicationId = "cc.sshshssh.halo"
        minSdk = 26
        targetSdk = 35
        versionCode = 13
        versionName = "0.2.5"
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources {
            excludes += arrayOf("DebugProbesKt.bin", "kotlin-tooling-metadata.json", "META-INF/*.version", "META-INF/**/LICENSE.txt")
        }
    }
    lint { checkReleaseBuilds = false }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("org.jetbrains.compose.material3:material3:1.13.0")
    // Kyant0/AndroidLiquidGlass (Apache-2.0): real backdrop blur + lens refraction
    implementation("io.github.kyant0:backdrop:2.0.2")
    implementation("com.mohamedrejeb.richeditor:richeditor-compose:1.3.0") {
        // We use BasicRichTextEditor (foundation only); the M2 material
        // artifact is not needed and cannot be fetched behind the proxy.
        exclude(group = "org.jetbrains.compose.material")
        exclude(group = "androidx.compose.material", module = "material")
    }
}
