import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

group = "com.astracode"
version = "0.1.0"

// Bundle the same pinned Gradle wrapper we test, without maintaining a second binary in source.
val starterAssets = layout.buildDirectory.dir("generated/starterAssets")
val bundleStarterWrapper by tasks.registering(Sync::class) {
    from(rootProject.projectDir) {
        include("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties")
        into("starter-wrapper")
    }
    into(starterAssets)
}

android {
    sourceSets.getByName("main").assets.srcDir(starterAssets)
    namespace = "com.astracode.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.astracode"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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

tasks.named("preBuild") { dependsOn(bundleStarterWrapper) }

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core-filesystem"))
    implementation(project(":feature-editor"))
    implementation(project(":feature-terminal"))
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

    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}
