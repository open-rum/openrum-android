plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.vanniktech.maven.publish)
}

android {
    namespace = "dev.openrum.okhttp"
    compileSdk = 35

    defaultConfig {
        minSdk = 21
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    kotlinOptions {
        jvmTarget = "1.8"
    }
}

dependencies {
    api(project(":openrum-android"))
    compileOnly(libs.okhttp)
    testImplementation(libs.okhttp)
    testImplementation(libs.junit.jupiter)
}

mavenPublishing {
    pom {
        name.set("OpenRUM OkHttp Integration")
        description.set("OkHttp interceptor for OpenRUM Android API monitoring and trace propagation.")
    }
}
