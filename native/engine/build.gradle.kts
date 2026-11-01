plugins {
    id("atelier.android.library")
}

android {
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_STL=c++_shared"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("CMakeLists.txt")
            version = libs.versions.cmake.get()
        }
    }

    // EngineFacadeTest erzeugt Surface-Objekte aus den android.jar-Attrappen.
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // InputSampleBatch ist Teil der öffentlichen API von EngineFacade.
    api(project(":core:input"))

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}
