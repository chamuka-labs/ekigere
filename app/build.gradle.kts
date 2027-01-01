plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val keystorePath = providers.gradleProperty("ekigere.keystore").filter { it.isNotBlank() }
val keystorePassword = providers.gradleProperty("ekigere.keystore.password")

android {
    namespace = "io.github.chamukalabs.ekigere"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.chamukalabs.ekigere"
        minSdk = 29
        targetSdk = 31
        // A release run passes both; its code always rises, which is what Android needs to accept an update.
        versionCode = providers.gradleProperty("ekigere.versionCode").map { it.toInt() }.getOrElse(1)
        versionName = providers.gradleProperty("ekigere.versionName").getOrElse("${providers.gradleProperty("ekigere.version").get()}-local")
        ndk { abiFilters += "arm64-v8a" }
    }

    // One key signs every build: Android refuses an update signed with another key, and uninstalling loses the records.
    if (keystorePath.isPresent) {
        signingConfigs.create("ekigere") {
            storeFile = file(keystorePath.get())
            storePassword = keystorePassword.get()
            keyAlias = "ekigere"
            keyPassword = keystorePassword.get()
        }
        buildTypes.configureEach { signingConfig = signingConfigs.getByName("ekigere") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    // Only the x86 builds of the two model runtimes clash, and an arm64 device never loads them.
    packaging { jniLibs.excludes += listOf("lib/x86/**", "lib/x86_64/**") }
    // The expected times in the tests are three hours ahead of UTC.
    testOptions { unitTests.all { it.systemProperty("user.timezone", "Etc/GMT-3") } }
    lint {
        abortOnError = true
        // Installed by hand on devices without a store, where API 31 rules let the recorder restart by itself.
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi")
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

val forbiddenGroups = listOf("com.google.android.gms", "com.google.firebase", "com.google.android.play")
val checkNoGoogleServices = tasks.register("checkNoGoogleServices") {
    val roots = listOf("debugRuntimeClasspath", "releaseRuntimeClasspath")
        .map { name -> configurations.named(name).flatMap { it.incoming.resolutionResult.rootComponent } }
    doLast {
        val seen = mutableSetOf<String>()
        val queue = ArrayDeque(roots.map { it.get() })
        while (queue.isNotEmpty()) {
            val component = queue.removeFirst()
            if (!seen.add(component.id.displayName)) continue
            component.dependencies.filterIsInstance<org.gradle.api.artifacts.result.ResolvedDependencyResult>()
                .forEach { queue.add(it.selected) }
        }
        val bad = seen.filter { id -> forbiddenGroups.any { id.startsWith(it) } }
        if (bad.isNotEmpty()) throw GradleException("Google services dependency found: $bad")
    }
}
tasks.named("preBuild") { dependsOn(checkNoGoogleServices) }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.androidx.exifinterface)
    implementation(libs.maplibre)
    implementation(libs.onnxruntime)
    // Fetched by tools/models/fetch_sherpa_aar.sh with a pinned sha256; its ONNX Runtime is linked in statically.
    implementation(files("libs/sherpa-onnx-static-link-onnxruntime-2.0.4.aar"))

    testImplementation(libs.junit)
}
