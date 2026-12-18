import com.vanniktech.maven.publish.MavenPublishBaseExtension

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.vanniktech.maven.publish) apply false
}

allprojects {
    group = property("GROUP").toString()
    version = property("VERSION_NAME").toString()
}

subprojects {
    plugins.withId("com.vanniktech.maven.publish") {
        extensions.configure<MavenPublishBaseExtension> {
            publishToMavenCentral(automaticRelease = true)
            if (findProperty("signingInMemoryKey") != null || findProperty("signing.secretKeyRingFile") != null) {
                signAllPublications()
            }
            coordinates(
                groupId = property("GROUP").toString(),
                artifactId = project.name,
                version = property("VERSION_NAME").toString(),
            )
            pom {
                url.set(property("POM_URL").toString())
                inceptionYear.set("2026")
                licenses {
                    license {
                        name.set(property("POM_LICENCE_NAME").toString())
                        url.set(property("POM_LICENCE_URL").toString())
                        distribution.set("repo")
                    }
                }
                developers {
                    developer {
                        id.set(property("POM_DEVELOPER_ID").toString())
                        name.set(property("POM_DEVELOPER_NAME").toString())
                        url.set("https://github.com/open-rum")
                    }
                }
                scm {
                    url.set(property("POM_SCM_URL").toString())
                    connection.set(property("POM_SCM_CONNECTION").toString())
                    developerConnection.set(property("POM_SCM_DEV_CONNECTION").toString())
                }
            }
        }
    }
}
