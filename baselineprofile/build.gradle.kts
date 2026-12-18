plugins {
    id("com.android.test")
    id("androidx.baselineprofile")
}

val androidxJunitVersion = rootProject.extra["androidxJunitVersion"] as String
val espressoVersion = rootProject.extra["espressoVersion"] as String
val benchmarkMacroVersion = rootProject.extra["benchmarkMacroVersion"] as String
val uiautomatorVersion = rootProject.extra["uiautomatorVersion"] as String

android {
    namespace = "one.mixin.android.baselineprofile"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        minSdk = 28
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    flavorDimensions += "channel"
    productFlavors {
        create("googlePlay") {
            dimension = "channel"
        }
        create("otherChannel") {
            dimension = "channel"
        }
    }

    targetProjectPath = ":app"
}

baselineProfile {
    useConnectedDevices = true
}

dependencies {
    implementation("androidx.test.ext:junit:$androidxJunitVersion")
    implementation("androidx.test.espresso:espresso-core:$espressoVersion")
    implementation("androidx.test.uiautomator:uiautomator:$uiautomatorVersion")
    implementation("androidx.benchmark:benchmark-macro-junit4:$benchmarkMacroVersion")
}

androidComponents {
    onVariants { v ->
        val artifactsLoader = v.artifacts.getBuiltArtifactsLoader()
        v.instrumentationRunnerArguments.put(
            "targetAppId",
            v.testedApks.map { artifactsLoader.load(it)?.applicationId ?: "one.mixin.messenger" },
        )
    }
}
