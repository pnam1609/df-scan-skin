plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val skinLimitsAssets = layout.buildDirectory.dir("generated/skinLimitsAssets")
val syncSkinLimitsAsset by tasks.registering(Sync::class) {
    from(rootProject.file("../skin_limits.json"))
    into(skinLimitsAssets)
}

android {
    namespace = "com.dfscan.fbotbridge"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.dfscan.fbotbridge"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "0.4.0-blacksite"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    sourceSets.getByName("main").assets.srcDir(skinLimitsAssets)
}

tasks.named("preBuild") {
    dependsOn(syncSkinLimitsAsset)
}
