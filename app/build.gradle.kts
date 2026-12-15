import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

// 阿里云号码认证/短信认证的密钥不进入仓库：本机写在 local.properties，CI 使用占位符。
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}
val localSecret = { key: String ->
    localProperties.getProperty(key, "FILL_ME").trim().ifEmpty { "FILL_ME" }
}

android {
    namespace = "cn.cqjszx.wenshu"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "cn.cqjszx.wenshu"
        minSdk = 29
        targetSdk = 37
        versionCode = 16
        versionName = "2.4"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        resourceConfigurations += setOf("zh", "en")

        resValue("string", "pnvs_scheme_key", localSecret("pnvs.scheme.key"))
        resValue("string", "sms_scene_code", localSecret("pnvs.sms.scene.code"))
        resValue("string", "pnvs_scheme_code", localSecret("pnvs.scheme.code"))
        buildConfigField("String", "QR_DEFAULT_SECRET",
            "\"${localSecret("qr.default.secret")}\"")
    }

    signingConfigs {
        if (keystoreProperties.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
            if (keystoreProperties.isNotEmpty()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        viewBinding = true
        resValues = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/*.kotlin_module",
            )
        }
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    // 阿里云号码认证 SDK 以 AAR 形式投放到 app/libs 后自动参与编译
    implementation(fileTree(mapOf("dir" to "libs", "includes" to listOf("*.aar"))))
    implementation(libs.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.core)
    implementation(libs.constraintlayout)
    implementation(libs.recyclerview)
    implementation(libs.androidx.coordinatorlayout)
    implementation(libs.androidx.print)

    implementation(libs.room.runtime)
    annotationProcessor(libs.room.compiler)

    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)

    implementation(libs.mlkit.barcode)
    implementation(libs.mlkit.text.chinese)
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
    // 仅测试作用域：用 POI 交叉校验自研 xlsx 解析器的结果，不进入 APK。
    testImplementation(libs.poi.ooxml)

    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
}
