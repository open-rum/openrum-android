plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.vanniktech.maven.publish)
}

android {
    namespace = "dev.openrum.android"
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
    api(project(":openrum-core"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.robolectric)
}

mavenPublishing {
    pom {
        name.set("OpenRUM Android SDK")
        description.set("Lightweight, crash-safe Android RUM SDK for OpenRUM.")
    }
}
