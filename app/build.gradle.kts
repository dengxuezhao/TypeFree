import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.typefree.ime"
    compileSdk = 36
    ndkVersion = "28.0.13004108"

    val usePrivateDict = project.findProperty("usePrivateDict") == "true"
    val appVersionCode = (project.findProperty("TYPEFREE_VERSION_CODE") as? String)?.trim()?.toIntOrNull() ?: 38
    val appVersionName = (project.findProperty("TYPEFREE_VERSION_NAME") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: "3.7.1"
    val appIdSuffix = (project.findProperty("TYPEFREE_APP_ID_SUFFIX") as? String)?.trim().orEmpty()
    val appLabelSuffix = (project.findProperty("TYPEFREE_APP_LABEL_SUFFIX") as? String)?.trim().orEmpty()

    defaultConfig {
        applicationId = "com.typefree.ime"
        if (appIdSuffix.isNotEmpty()) {
            applicationIdSuffix = appIdSuffix
        }
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("boolean", "USE_PRIVATE_DICT", usePrivateDict.toString())
        buildConfigField("boolean", "IS_XIAOHE_FLAVOR", "false")
        manifestPlaceholders["appLabel"] = if (appLabelSuffix.isNotEmpty()) "TypeFree $appLabelSuffix" else "@string/app_name"
        manifestPlaceholders["imeLabel"] = if (appLabelSuffix.isNotEmpty()) "TypeFree $appLabelSuffix (AI Voice Keyboard)" else "@string/ime_name"
        manifestPlaceholders["accessibilityLabel"] = if (appLabelSuffix.isNotEmpty()) "TypeFree $appLabelSuffix 悬浮语音胶囊" else "@string/accessibility_service_label"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    val keystoreProperties = Properties().apply {
        val propsFile = rootProject.file("keystore.properties")
        if (propsFile.isFile) {
            propsFile.reader(Charsets.UTF_8).use { load(it) }
        }
    }

    fun signingValue(propKey: String, envKey: String): String? {
        return keystoreProperties.getProperty(propKey)?.trim()?.takeIf { it.isNotEmpty() }
            ?: System.getenv(envKey)?.trim()?.takeIf { it.isNotEmpty() }
    }

    val releaseStorePath = signingValue("storeFile", "TYPEFREE_KEYSTORE_PATH")
    val releaseStorePassword = signingValue("storePassword", "TYPEFREE_KEYSTORE_PASSWORD")
    val releaseKeyAlias = signingValue("keyAlias", "TYPEFREE_KEY_ALIAS")
    val releaseKeyPassword = signingValue("keyPassword", "TYPEFREE_KEY_PASSWORD")
    val releaseStoreFile = releaseStorePath?.let { path -> rootProject.file(path) }

    signingConfigs {
        if (
            releaseStoreFile != null &&
            releaseStoreFile.isFile &&
            releaseStorePassword != null &&
            releaseKeyAlias != null &&
            releaseKeyPassword != null
        ) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    flavorDimensions += "edition"

    productFlavors {
        create("standard") {
            dimension = "edition"
            isDefault = true
        }

        create("xiaohe") {
            dimension = "edition"
            buildConfigField("boolean", "USE_PRIVATE_DICT", "true")
            buildConfigField("boolean", "IS_XIAOHE_FLAVOR", "true")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    bundle {
        language {
            enableSplit = false
        }
    }

    val privateDictDir = rootProject.file("local_private")
    val stagedStandardAssetsDir = layout.buildDirectory.dir("generated/standardCleanAssets")
    val stagedXiaoheAssetsDir = layout.buildDirectory.dir("generated/xiaoheDictAssets")
    val stagedPrivateAssetsDir = layout.buildDirectory.dir("generated/privateDictAssets")

    // Public `standard` builds MUST NEVER bundle Xiaohe YinXing codetables (flypy_dict.tsv / flypy_dz.tsv / flypy.*).
    // Only the local testing `xiaohe` flavor (or explicit -PusePrivateDict=true) receives Xiaohe YinXing tables.
    val stageStandardCleanAssets = tasks.register<Sync>("stageStandardCleanAssets") {
        from("src/main/assets") {
            exclude(
                "flypy_dict.tsv",
                "flypy_dz.tsv",
                "flypy_*",
                "**/flypy.schema.yaml",
                "**/flypy.table.bin",
                "**/flypy.prism.bin",
                "**/flypy.reverse.bin",
                "**/flypydz.*"
            )
        }
        into(stagedStandardAssetsDir)
    }

    val stageXiaoheDictAssets = tasks.register<Sync>("stageXiaoheDictAssets") {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
        from("src/main/assets") {
            include("flypy_dict.tsv", "flypy_dz.tsv")
        }
        if (privateDictDir.exists()) {
            from(privateDictDir) {
                include("flypy_dict.tsv", "flypy_dz.tsv")
            }
        }
        into(stagedXiaoheAssetsDir)
    }

    if (usePrivateDict && privateDictDir.exists()) {
        val stagePrivateFlypyAssets = tasks.register<Sync>("stagePrivateFlypyAssets") {
            from("src/main/assets") {
                include("rime/**", "preset_schemas/**")
            }
            from(privateDictDir) {
                include("flypy_dict.tsv", "flypy_dz.tsv")
            }
            into(stagedPrivateAssetsDir)
        }
        tasks.named("preBuild") {
            dependsOn(stagePrivateFlypyAssets)
        }
    } else {
        tasks.named("preBuild") {
            dependsOn(stageStandardCleanAssets, stageXiaoheDictAssets)
        }
    }

    sourceSets {
        getByName("main") {
            if (usePrivateDict && privateDictDir.exists()) {
                assets.setSrcDirs(listOf(stagedPrivateAssetsDir))
            } else {
                assets.setSrcDirs(listOf(stagedStandardAssetsDir))
            }
        }
        getByName("xiaohe") {
            assets.srcDir(stagedXiaoheAssetsDir)
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":rime"))
    implementation(project(":localai-native"))

    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.savedstate:savedstate-ktx:1.2.1")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.google.code.gson:gson:2.15.0")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    implementation(files("libs/sherpa-onnx-static-link-onnxruntime-2.0.2.aar"))
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("org.apache.commons:commons-compress:1.28.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation(project(":core"))
}
