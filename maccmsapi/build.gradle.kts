import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.kotlinSerialization)
}

// 离线构建：本地缓存里只躺着一份 atomicfu 0.23.2，KMP 的 metadata 变换却要 0.23.1。
// picaapi 早就在缓存里解析过，新模块首次解析就卡住 —— 统一压到缓存里有的那版。
configurations.all {
    resolutionStrategy {
        force("org.jetbrains.kotlinx:atomicfu:0.23.2")
    }
}

kotlin {
    androidLibrary {
        namespace = "com.picacompose.maccmsapi"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()

        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
    }

    jvm()

    sourceSets {
        commonMain.dependencies {
            // 只要 Cloudflare 地址池那一套（`CloudflareIps` / `ImageIps`）：
            // 苹果CMS 站跟主站一样挂在 Cloudflare 后面，优选池对两边通用。
            // 对外签名里只有 HttpClientEngine 和 @Serializable 模型，这两个必须是 api。
            api(libs.ktor3.client.core)
            api(libs.kotlinx.serialization.json)
            // 优选池 / picaLog 属于内部实现，别顺着 maccmsapi 泄漏到调用方。
            implementation(projects.picaapi)
            implementation(libs.kotlinx.coroutines.core)
        }

        androidMain.dependencies {
            implementation(libs.ktor3.client.okhttp)
        }

        jvmMain.dependencies {
            implementation(libs.ktor3.client.okhttp)
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
