plugins {
    alias(libs.plugins.android.library)
}

val hasGenericLibs = file("../native/out/generic-apk/arm64-v8a/libmpv_generic.so").exists()

android {
    namespace = "com.vibeplayer.player"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = "30.0.16248370"

    defaultConfig {
        minSdk = 26
        buildConfigField("boolean", "HAS_GENERIC_LIBS", "$hasGenericLibs")

        consumerProguardFiles("consumer-rules.pro")

        ndk {
            abiFilters.add("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                arguments("-DANDROID_STL=c++_shared")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    // Log and the like do nothing in the plain JVM tests.
    testOptions.unitTests.isReturnDefaultValues = true

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        getByName("main") {
            jniLibs.directories.add("src/main/jniLibs")
            // libX_generic.so for processors the tuned libraries cannot run on (native/pack_generic.sh).
            if (hasGenericLibs) jniLibs.directories.add("../native/out/generic-apk")
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
}
