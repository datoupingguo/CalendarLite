plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("androidx.room")
    id("kotlin-kapt")
}

android {
    namespace = "com.example.calendarlite"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.calendarlite" // 占位包名,待用户确定正式包名后改
        minSdk = 26   // 覆盖 HyperOS 2(Redmi K80)没问题
        targetSdk = 35
        // 第三轮复审修复:versionCode 必须随每次交付递增,之前一直没动过。
        // 本轮(自定义重复/自定义提醒分钟数UI还原)继续递增。
        versionCode = 10
        versionName = "0.10.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false // 第一批先不开混淆,避免影响真机冒烟排查问题;后续批次再评估开启
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            // 调试构建不许登录用户主账号(需求文档第7节硬性要求),
            // 这里不做代码层面的强制,靠流程约定:调试构建默认不预置任何账号凭据。
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
        // 设置页还原新增:"关于日历"对话框要显示版本号,需要 BuildConfig.VERSION_NAME/
        // VERSION_CODE——AGP 8.x 默认关闭 BuildConfig 生成,这里显式打开。
        buildConfig = true
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2") // 审查时发现漏掉的依赖:月历网格/事件列表/同步冲突列表等多处用到 RecyclerView
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.viewpager2:viewpager2:1.1.0") // 事件详情弹层左右滑动切天用
    implementation("androidx.fragment:fragment-ktx:1.8.5") // MonthViewFragment 用到 by viewModels{}
    // 应用需求变更:三日视图已整体删除,不再保留(ThreeDayViewFragment/ThreeDayGridView 等)。

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    kapt("androidx.room:room-compiler:2.6.1")

    implementation("androidx.work:work-runtime-ktx:2.10.0")

    // CalDAV 同步用的 HTTP 客户端,解析/序列化 ICS 不依赖第三方日历库(自己写,见需求文档的
    // "不复制小米代码资源"相关硬性要求 —— 这条其实是关于不拿小米的代码,不是不能用通用开源库,
    // 但 ICS 这一块为了保证"原样保留未知字段"的无损往返,前面已经决定自己写编解码器)。
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}
