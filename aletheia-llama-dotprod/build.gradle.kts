// 20/12/2026: second arm64-v8a build of the SAME llama.cpp JNI sources (app/src/main/cpp) compiled for
// armv8.2-a+dotprod (no fp16). Packaged next to libaletheia_llama.so; AletheiaNativeLibrary picks it at runtime
// only when every core reports asimddp, and falls back to the base library on any load failure.
// Keep cppFlags and arguments identical to app/build.gradle.kts except the two marked lines.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "it.grg.flighttimeapp.llamadotprod"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
        if (project.findProperty("aletheiaSkipNative") != "true") {
            externalNativeBuild {
                cmake {
                    abiFilters += listOf("arm64-v8a")
                    cppFlags += listOf("-O3", "-fvisibility=hidden", "-ffunction-sections", "-fdata-sections")
                    arguments += listOf(
                        "-DALETHEIA_LIB_NAME=aletheia_llama_dotprod", // differs from app
                        "-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod",      // differs from app
                        "-DANDROID_STL=c++_shared",
                        "-DLLAMA_CURL=OFF",
                        "-DLLAMA_BUILD_COMMON=ON",
                        "-DLLAMA_BUILD_TESTS=OFF",
                        "-DLLAMA_BUILD_EXAMPLES=OFF",
                        "-DLLAMA_BUILD_SERVER=OFF",
                        "-DGGML_OPENMP=OFF",
                        "-DGGML_LLAMAFILE=OFF",
                        "-DGGML_NATIVE=OFF",
                        "-DBUILD_SHARED_LIBS=OFF",
                        "-DCMAKE_BUILD_TYPE=Release"
                    )
                }
            }
        }
    }

    if (project.findProperty("aletheiaSkipNative") != "true") {
        externalNativeBuild {
            cmake {
                path = file("../app/src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
        ndkVersion = "27.0.12077973"
    }
}
