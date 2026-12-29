plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 버전: CI에서는 태그(v1.2.3)로 -PappVersion=1.2.3을 넘긴다. 로컬 기본값은 gradle.properties.
val appVersion = (findProperty("appVersion") as String?) ?: "0.0.0"
val appVersionCode = appVersion.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }.let {
    it.getOrElse(0) { 0 } * 10000 + it.getOrElse(1) { 0 } * 100 + it.getOrElse(2) { 0 }
}.coerceAtLeast(1)

android {
    namespace = "com.happybrown.busarrival"
    compileSdk = 35

    // APK 파일명: BusArrival-<versionName>-<buildType>.apk
    base {
        archivesName.set("BusArrival-$appVersion")
    }

    defaultConfig {
        applicationId = "com.happybrown.busarrival"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersion
    }

    signingConfigs {
        // 비공개 서명 키는 GitHub Actions Secrets에서 받아 사용한다. 저장소에는 넣지 않는다.
        val ksPath = System.getenv("BUSARRIVAL_KEYSTORE_FILE")
        val storePass = System.getenv("BUSARRIVAL_KEYSTORE_PASSWORD")
        val alias = System.getenv("BUSARRIVAL_KEY_ALIAS")
        val keyPass = System.getenv("BUSARRIVAL_KEY_PASSWORD")
        if (listOf(ksPath, storePass, alias, keyPass).all { !it.isNullOrBlank() }) {
            create("release") {
                storeFile = file(ksPath!!)
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
}
