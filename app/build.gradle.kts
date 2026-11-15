import java.util.Properties
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
}

// 지도 타일 주소(API 키 포함)는 깃에 올라가지 않는 local.properties에 둔다.
// 예) mapTileUrl=https://api.maptiler.com/maps/dataviz-light/256/{z}/{x}/{y}.png?key=발급받은키
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

// A baked mesh is used only when its source fingerprint matches this APK.
val modelSources = (fileTree("src/main/java/com/example/hyundai_sun/model3d") { include("*.kt") }.files +
    file("src/main/java/com/example/hyundai_sun/cabin/VehicleGeometry.kt")).sortedBy { it.name }
val modelDigest = MessageDigest.getInstance("SHA-256")
// Windows(core.autocrlf)에서 받은 CRLF 파일도 같은 지문이 나오게 줄바꿈을 LF로 맞춘다.
modelSources.forEach { modelDigest.update(it.readText().replace("\r\n", "\n").toByteArray()) }
val modelRevision = modelDigest.digest().joinToString("") { "%02x".format(it) }

android {
    namespace = "com.example.hyundai_sun"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.example.hyundai_sun"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "GRANDEUR_MODEL_REVISION", "\"$modelRevision\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "MAP_TILE_URL", "\"${localProperties.getProperty("mapTileUrl", "")}\"")
        // 나중에 출발할 때의 예상 교통 (SK open API · TMAP 타임머신 자동차 길 안내)
        buildConfigField("String", "TMAP_APP_KEY", "\"${localProperties.getProperty("tmapAppKey", "")}\"")
    }

    buildFeatures {
        buildConfig = true
    }
    // AAOS 공개 차량 속도 API. 일반 태블릿에도 설치할 수 있게 optional로 선언한다.
    useLibrary("android.car", false)

    // 배포(release) 서명: 열쇠 파일 경로·비밀번호는 깃에 올라가지 않는 local.properties 에 둔다
    signingConfigs {
        create("release") {
            localProperties.getProperty("releaseStoreFile")?.let { path ->
                storeFile = file(path)
                storePassword = localProperties.getProperty("releaseStorePassword")
                keyAlias = localProperties.getProperty("releaseKeyAlias")
                keyPassword = localProperties.getProperty("releaseKeyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // 같은 태블릿에 다른 작업 빌드를 나란히 설치할 때: ./gradlew installDebug -PappIdSuffix=.route
            (project.findProperty("appIdSuffix") as String?)?.let { applicationIdSuffix = it }
        }
        release {
            if (localProperties.getProperty("releaseStoreFile") != null) signingConfig = signingConfigs.getByName("release")
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303") // 단위 테스트에서 경로 JSON 파싱 (안드로이드 org.json은 JVM 테스트에서 동작 안 함)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    implementation("ai.pleos.playground:Vehicle:2.3.2")
    implementation("ai.pleos.playground:TextToSpeech:3.3.1")
    implementation("ai.pleos.playground:NaviHelper:3.0.5")
    implementation("androidx.car.app:app:1.7.0") // 안드로이드 오토: 휴대폰 앱을 차 화면에 (내비게이션 템플릿 + 직접 그리는 3D 화면)
    implementation("org.osmdroid:osmdroid-android:6.1.20") // 지도 표시 (타일 주소는 local.properties의 mapTileUrl)
}

// These opt-in tests produce review files/assets even when source inputs are unchanged.
tasks.withType<Test>().configureEach {
    val bake = providers.environmentVariable("GRANDEUR_BAKE").orElse("")
    val web = providers.environmentVariable("GRANDEUR_WEB").orElse("")
    val preview = providers.environmentVariable("GRANDEUR_PREVIEW").orElse("")
    inputs.property("grandeurBake", bake)
    inputs.property("grandeurWeb", web)
    inputs.property("grandeurPreview", preview)
    inputs.property("grandeurPreviewOnly", providers.environmentVariable("GRANDEUR_PREVIEW_ONLY").orElse(""))
    outputs.upToDateWhen { bake.get().isEmpty() && web.get().isEmpty() && preview.get().isEmpty() }
}
