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

    // APK 파일명: BusEta-<versionName>-<buildType>.apk
    base {
        archivesName.set("BusEta-$appVersion")
    }

    defaultConfig {
        // v0.7.2: 사용자 요청으로 applicationId 를 com.brown.buseta 로 바꿨다.
        // 기존 설치(com.happybrown.busarrival, 버스 도착 알림)와는 다른 앱으로 설치된다
        // (기존 앱은 지우지 않는 한 그대로 남고 설정도 자동으로 넘어오지 않는다 —
        //  기존 앱에서 JSON 백업을 내보낸 뒤 새 앱에서 가져와야 한다).
        // 서명 키는 기존 릴리스와 같은 BUSARRIVAL_KEYSTORE_* 시크릿을 그대로 쓴다.
        // 코드가 사는 namespace(com.happybrown.busarrival)는 그대로 두어 패키지 이동을 피했다.
        applicationId = "com.brown.buseta"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersion
    }

    signingConfigs {
        // 비공개 서명 키는 GitHub Actions Secrets에서 받아 사용한다. 저장소에는 넣지 않는다.
        // 환경변수 이름(BUSARRIVAL_KEYSTORE_*)은 기존 릴리스 서명과 이어지도록 그대로 둔다.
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

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // v0.9.0: 정류장 반경 이탈을 주기적 위치 조회 대신 지오펜스 이벤트로 받는다
    implementation("com.google.android.gms:play-services-location:21.3.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
