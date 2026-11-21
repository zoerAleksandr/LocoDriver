import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id(Plugins.android_lib)
    id(Plugins.kotlin_android)
    id(Plugins.compose_compiler)
    id(Plugins.vkIdManifest)
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Помечаем domain Route-классы как стабильные → ItemHomeScreen становится skippable
composeCompiler {
    stabilityConfigurationFiles.add(
        project.layout.projectDirectory.file("compose_compiler_config.conf")
    )
    // Включается только при -Pcompose.compiler.reports=true:
    // ./gradlew :features:route:assembleRelease -Pcompose.compiler.reports=true
    // Отчёты появятся в features/route/build/compose_compiler/
    if (project.findProperty("compose.compiler.reports") == "true") {
        reportsDestination = layout.buildDirectory.dir("compose_compiler")
        metricsDestination = layout.buildDirectory.dir("compose_compiler")
    }
}

android {
    namespace = "com.z_company.route"
    compileSdk = Apps.compile_sdk_version

    // ogg-фрагменты озвучки хранятся несжатыми: SoundPool требует openFd (прямое смещение в файле)
    androidResources {
        noCompress += "ogg"
    }

    defaultConfig {
        minSdk = Apps.min_sdk_version

        testInstrumentationRunner = Apps.test_instrumentation_runner
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = Apps.java_compatibility_version
        targetCompatibility = Apps.java_compatibility_version
    }
//    kotlinOptions {
//        jvmTarget = Apps.jvm_target_version
//    }
    buildFeatures {
        compose = true
    }
}
kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.fromTarget(Apps.jvm_target_version)
    }
}

dependencies {
    coreLibraryDesugaring(Libs.desugaring)

    implementation(Libs.oneTapVkId)
    implementation(Libs.vkId)
    implementation(platform(Libs.rustore_bom))
    implementation(Libs.rustore_review)
    implementation(Libs.rustore_sdk_appupdate)
    implementation(Libs.gson)

    implementation(project(Libs.project_core_android))
    implementation(project(Libs.project_domain))
    implementation(project(Libs.project_data_remote))

//    implementation(Libs.lifecycle_runtime_compose)
    implementation(Libs.activity_compose)
    implementation(Libs.core_ktx)
    implementation(Libs.lifecycle_viewmodel_ktx)

    implementation(Libs.compose_ui)
    implementation(Libs.compose_material3)
    implementation(Libs.reorderable)
    implementation(Libs.maplibre)
    implementation(Libs.ui_tooling_preview)

    implementation(Libs.koin_core)
    implementation(Libs.koin_android)
    implementation(Libs.koin_androidx_compose)

    implementation(Libs.constraint_layout)

    implementation(Libs.accompanist_swipe_refresh)
    implementation(Libs.accompanist_navigation_animation)

    implementation(Libs.accompanist_pager)
    implementation(Libs.accompanist_pager_indicator)

    implementation(Libs.coil_compose)
    implementation(Libs.maxkeppeler_sheets)
    implementation(Libs.rebugger)

    implementation(Libs.kotlinx_date_time)

    implementation(Libs.retrofit2)

    implementation(project(mapOf("path" to ":data_local")))
//    debugImplementation("androidx.compose.ui:ui-tooling:1.6.6")
    debugImplementation("com.squareup.leakcanary:leakcanary-android:2.14")

    testImplementation(TestLibs.kotlin_test)
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:${Versions.coroutines_version}")

    androidTestImplementation(TestLibs.ext_junit)
    androidTestImplementation(TestLibs.test_runner)
}
