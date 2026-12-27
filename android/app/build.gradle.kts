plugins { id("com.android.application") }

android {
    namespace = "io.github.rimcatja.xdm"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.rimcatja.xdm"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    buildTypes {
        // 専用の署名鍵はまだ無いため、ビルドしたPCのデバッグ鍵で署名する
        release { signingConfig = signingConfigs.getByName("debug") }
    }
}
