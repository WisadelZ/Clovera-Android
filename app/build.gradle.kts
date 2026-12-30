import com.android.build.api.variant.FilterConfiguration
import java.util.Properties

/** 云端非发布出包单架构开关：-Pclovera.buildAbi=arm64-v8a|x86_64；为空时保持默认全量 3 包。 */
val cloveraBuildAbi = (findProperty("clovera.buildAbi") as String?)
    ?.trim()
    ?.lowercase()
    .orEmpty()
require(cloveraBuildAbi.isEmpty() || cloveraBuildAbi == "arm64-v8a" || cloveraBuildAbi == "x86_64") {
    "clovera.buildAbi 仅支持 arm64-v8a 或 x86_64（当前：$cloveraBuildAbi）"
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.chaquo.python")
    // 界面截图预览：recordRoborazziDebug 生成 PNG 画廊，不产出 APK
    id("io.github.takahirom.roborazzi")
}

android {
    namespace = "com.j2pmobile.android"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.j2pmobile.android"
        minSdk = 24          // Chaquopy 17.0 requires minSdk >= 24
        targetSdk = 36
        versionCode = 2999000
        versionName = "v3.0.0-beta.1"

        // Chaquopy 强制要求 ndk.abiFilters 写在 defaultConfig（写进 buildType 会直接报错）。
        // 默认（无参）声明支持的 ABI 全集，由下面的 splits 产出 3 个包；单架构模式只保留所选 ABI 并关闭 splits。
        ndk {
            abiFilters += if (cloveraBuildAbi.isNotEmpty()) {
                listOf(cloveraBuildAbi)
            } else {
                listOf("arm64-v8a", "x86_64")
            }
        }
    }

    // 【ABI 输出】默认一次出 3 个包；传入 -Pclovera.buildAbi=arm64-v8a|x86_64 时关闭 splits，
    // 只用 defaultConfig.ndk.abiFilters 构建所选单架构单包（2026-12-28 主人指示：非发布出包云端只出单架构，
    // 避免三倍打包 CPU；AGP 不允许 splits.abi 与 ndk.abiFilters 同时冲突存在，故单架构走纯 abiFilters）：
    //   app-<buildType>-arm64-v8a.apk  —— 仅 arm64-v8a（默认 splits 模式，真机，体积最小）
    //   app-<buildType>-x86_64.apk     —— 仅 x86_64（默认 splits 模式，模拟器，体积最小）
    //   app-<buildType>.apk            —— 默认 splits 模式的双架构 universal；单架构模式下为唯一所选架构包
    splits {
        abi {
            isEnable = cloveraBuildAbi.isEmpty()
            reset()
            if (cloveraBuildAbi.isEmpty()) {
                include("arm64-v8a", "x86_64")
                isUniversalApk = true
            }
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // 【签名固定】debug 包必须始终用同一把密钥，否则「覆盖安装」会因签名不一致而失败
    // （曾发生：构建环境未设 ANDROID_USER_HOME 时，AGP 会在 ~/.android 新建一把
    //   debug.keystore，导致 APK 签名与之前的包不同，只能卸载原包再装）。
    // 密钥收在工程的 keystore/ 下（已 gitignore，不随仓库分发）：
    // - 本地有它 → 显式使用，签名稳定；
    // - 全新克隆没有它 → 不配置签名，回退到 AGP 自动生成的调试密钥，仍可构建。
    val fixedKeystore = rootProject.file("keystore/debug.keystore")
    if (fixedKeystore.exists()) {
        signingConfigs {
            create("debugFixed") {
                storeFile = fixedKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    // 无设备 Compose 渲染预览（仅测试源集，不进 APK）：
    // - isIncludeAndroidResources：Robolectric 需要读取真实资源；
    // - isReturnDefaultValues：保持 false，避免 android.jar 桩方法静默返回 0/null；
    // - 截图按输出目录内相对路径落盘；pixelCopyRenderMode=hardware 供 Robolectric 截图使用。
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = false
            all {
                it.systemProperty(
                    "roborazzi.record.filePathStrategy",
                    "relativePathFromRoborazziContextOutputDirectory"
                )
                it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
            }
        }
    }

    buildTypes {
        debug {
            if (fixedKeystore.exists()) {
                signingConfig = signingConfigs.getByName("debugFixed")
            }
        }
        release {
            // 出发布包时用： gradlew assembleRelease（会产出 arm64-v8a / x86_64 / 双架构 共 3 个包）
            isMinifyEnabled = false
            // 临时沿用工程内密钥，保证产物可安装验证；正式发布前须换成独立的 release 密钥。
            if (fixedKeystore.exists()) {
                signingConfig = signingConfigs.getByName("debugFixed")
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

chaquopy {
    defaultConfig {
        // 与目标 Python 主次号一致 (Chaquopy 17.0 要求)
        version = "3.11"
        // 宿主 Python（仅构建期使用，打包进 APK 的是 Chaquopy 自己的运行时）。
        // 路径**不写死在源码里**（源码需保持不含本机路径），按以下顺序取：
        //   1. -Pchaquopy.buildPython=<路径>  或环境变量 CHAQUOPY_BUILD_PYTHON
        //   2. local.properties 里的 chaquopy.buildPython（该文件已 gitignore，属本机配置）
        //   3. 都没有 → 不设置，交给 Chaquopy 自行探测（便于仓库被他人克隆后构建）
        val localProps = Properties().apply {
            rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
        }
        val buildPythonPath = (findProperty("chaquopy.buildPython") as String?)?.takeIf { it.isNotBlank() }
            ?: System.getenv("CHAQUOPY_BUILD_PYTHON")?.takeIf { it.isNotBlank() }
            ?: localProps.getProperty("chaquopy.buildPython")?.takeIf { it.isNotBlank() }
        if (buildPythonPath != null) buildPython(buildPythonPath)
        pip {
            // 依赖策略：全局关闭自动依赖解析（--no-deps），然后逐个显式声明。
            //
            // 原因：jmcomic -> curl-cffi、img2pdf -> pikepdf 这两个原生依赖在 Chaquopy 索引里
            // 没有安卓轮子（curl-cffi: "from versions: none"；pikepdf 索引中不存在），
            // 若开启自动解析，pip 会因找不到它们而直接失败。
            //
            // 【重要】Pillow 的原生库不在它自己的 wheel 里，而是由两个独立伴随包提供
            // （已核对其 wheel 元数据：Requires-Dist: chaquopy-freetype, chaquopy-libjpeg）。
            // 因此必须显式安装它们，否则 PIL/_imaging.so 会报
            //   "dlopen failed: library libjpeg_chaquopy.so not found"
            options("--no-deps")

            // 业务核心
            // jmcomic 必须 >= 2.7.7：签到的 get_daily / daily_checkin 是 2.7.7 才加的
            // （锁 2.7.4 时签到会报 AttributeError）。桌面端跑的正是 2.7.7，
            // 依赖集未变（commonx>=0.6.38 / curl-cffi / pillow / pycryptodome / pyyaml）。
            install("jmcomic==2.7.7")
            install("commonx==0.6.40")     // jmcomic 依赖：HTTP 后端与工具
            install("pillow")              // 图片处理
            install("chaquopy-libjpeg")    // ← Pillow 的原生伴随库（必需）
            install("chaquopy-freetype")   // ← Pillow 的原生伴随库（必需）
            install("pycryptodome")        // 账号加密
            install("pyyaml")              // 配置序列化

            // 网络与 PDF
            install("requests")            // HTTP 后端 requests
            install("charset-normalizer")  // requests 依赖
            install("idna")                // requests 依赖
            install("urllib3")             // requests 依赖
            install("certifi")             // requests 依赖
            install("img2pdf")             // 图片合成 PDF
            install("pypdf")               // 替代 pikepdf：元数据 + 取页图

            // 应用内 SOCKS5 代理（纯 Python、无原生代码；仅 requests 走 socks5h:// 时使用）
            install("PySocks==1.7.1")
        }
    }
}

// 【产物命名】把 splits 产出的 APK 改成「架构后缀」形式，便于发布时一眼区分：
//   单架构（带 ABI 过滤）→ app-<buildType>-<abi>.apk
//   双架构 universal（无 ABI 过滤）→ app-<buildType>.apk（无后缀）
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val abi = output.filters.firstOrNull {
                it.filterType == FilterConfiguration.FilterType.ABI
            }?.identifier
            output.outputFileName.set(
                if (abi == null) "app-${variant.name}.apk"
                else "app-${variant.name}-$abi.apk"
            )
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // ---- 无设备渲染预览（仅测试源集，不进 APK）----
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.80.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.80.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-junit-rule:1.80.0")
    testImplementation(platform("androidx.compose:compose-bom:2026.09.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// 预览报告默认按原图尺寸展示，3 倍密度截图在桌面浏览器里过大。
// 记录完成后只给报告注入展示宽度样式，PNG 本身保持原分辨率。
val roborazziReportFile = layout.buildDirectory.file("reports/roborazzi/debug/index.html")
tasks.matching { it.name == "recordRoborazziDebug" }.configureEach {
    val reportFile = roborazziReportFile.get().asFile
    doLast {
        if (reportFile.isFile) {
            val style =
                "<style id=\"j2p-preview-style\">img{max-width:281px!important;height:auto!important;}</style>"
            val html = reportFile.readText()
            val existing = Regex("<style id=\"j2p-preview-style\">.*?</style>")
            val updated = if (existing.containsMatchIn(html)) {
                existing.replace(html, style)
            } else {
                html.replace("</head>", "$style</head>")
            }
            reportFile.writeText(updated)
        }
    }
}