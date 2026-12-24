import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

group = "com.astracode"
version = "0.11.0"

android {
    namespace = "com.astracode.app"
    compileSdk = 36
    // Compile the exact shipped Kotlin product templates in the Android test variant.
    sourceSets.getByName("androidTest").java.srcDir("src/main/assets/starter-products")
    packaging.jniLibs {
        useLegacyPackaging = true
        keepDebugSymbols += "**/libastra_*.so"
    }

    defaultConfig {
        applicationId = "com.astracode"
        minSdk = 26
        // Direct-distribution runtime for native Termux packages.
        targetSdk = if (providers.gradleProperty("astraOnlinePackages").orElse(providers.gradleProperty("astraDeveloper")).orNull == "true") 28 else 36
        versionCode = 17
        versionName = "1.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Leave local release builds unsigned unless the owner provides a keystore.
    val signingFile = providers.environmentVariable("ASTRA_SIGNING_FILE").orNull
    val apkSigning = signingFile?.let { location ->
        signingConfigs.create("apkSigning") {
            storeFile = rootProject.file(location)
            storePassword = providers.environmentVariable("ASTRA_STORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("ASTRA_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("ASTRA_KEY_PASSWORD").get()
        }
    }
    buildTypes {
        getByName("release") {
            signingConfig = apkSigning
        }
        // This release can coexist with both the regular and preview installs.
        create("standalone") {
            initWith(getByName("release"))
            applicationIdSuffix = ".standalone"
            versionNameSuffix = "-standalone"
            matchingFallbacks += listOf("release")
        }
        create("preview") {
            initWith(getByName("debug"))
            applicationIdSuffix = if (providers.gradleProperty("astraSideBySide").orNull == "true") ".preview11" else ".preview"
            versionNameSuffix = "-preview"
            matchingFallbacks += listOf("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        animationsDisabled = true
    }
}

// Build each starter from the exact wrapper shipped in this repository.
abstract class BundleStarterWrapper : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val wrapperFiles: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun bundle() {
        val root = outputDirectory.get().asFile.resolve("starter-wrapper")
        for (source in wrapperFiles.files) {
            val folder = if (source.name.startsWith("gradle-wrapper.")) root.resolve("gradle/wrapper") else root
            folder.mkdirs()
            source.copyTo(folder.resolve(source.name), overwrite = true)
        }
    }
}

androidComponents {
    onVariants { variant ->
        val wrapper = tasks.register<BundleStarterWrapper>("bundle${variant.name.replaceFirstChar { it.uppercase() }}StarterWrapper") {
            wrapperFiles.from(
                rootProject.file("gradlew"),
                rootProject.file("gradlew.bat"),
                rootProject.file("gradle/wrapper/gradle-wrapper.jar"),
                rootProject.file("gradle/wrapper/gradle-wrapper.properties"),
            )
        }
        variant.sources.assets?.addGeneratedSourceDirectory(wrapper, BundleStarterWrapper::outputDirectory)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.javascriptengine:javascriptengine:1.0.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jsoup:jsoup:1.18.3")
    // Safe local data-only validators with input/depth/alias limits in Editor X.
    implementation("org.snakeyaml:snakeyaml-engine:2.9")
    implementation("org.tomlj:tomlj:1.1.1")
    implementation("org.smali:dexlib2:2.5.2")
    implementation(project(":core-filesystem"))
    implementation(project(":feature-editor"))
    implementation("org.commonmark:commonmark:0.26.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.26.0")
    implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.26.0")
    implementation(project(":feature-terminal"))
    implementation(project(":termux-core"))
    implementation(project(":core-connectors"))
    implementation(project(":core-buildengine"))
    implementation("androidx.documentfile:documentfile:1.1.0")

    val composeBom = platform("androidx.compose:compose-bom:2026.06.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20260814")

    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}
