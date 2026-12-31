// 根项目 build 文件。版本号先按 2025 年末的 AGP/Kotlin 稳定线写,
// 接手实现时如果和你本地 Android Studio 自带的版本冲突,以 Android Studio 的
// Project Wizard 生成的版本为准——这几个版本号是我按经验给的默认值,不是验证过的。
plugins {
    id("com.android.application") version "8.7.0" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("androidx.room") version "2.6.1" apply false
}
