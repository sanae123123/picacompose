import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    androidLibrary {
        namespace = "com.picacompose.picaapi"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()

        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
    }

    jvm()

    sourceSets {
        commonMain.dependencies {
            api(libs.ktor3.client.core)
            api(libs.kotlinx.serialization.json)
            api(libs.kotlinx.coroutines.core)
        }

        androidMain.dependencies {
            implementation(libs.ktor3.client.okhttp)
        }

        jvmMain.dependencies {
            // 桌面端跟 Android 用同一套网络栈：OkHttp 有 `Dns` 钩子，能按 IP 钉目标地址、
            // 记下每条连接落在哪台边缘。CIO 没有这个钩子，桌面端的优选、DoH、坏边缘记录
            // 全都无从下手 —— 三条线路一起退化成系统解析。
            implementation(libs.ktor3.client.okhttp)
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
