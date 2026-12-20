import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val keystoreProps = Properties().apply {
    val f = rootProject.file("release/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.paper.office"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.paper.office"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        vectorDrawables.useSupportLibrary = true
    }

    signingConfigs {
        create("release") {
            if (keystoreProps.isNotEmpty()) {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // POI / XMLBeans load schema classes reflectively by name; shrinking is disabled to
            // guarantee every OOXML type stays available on device.
            isMinifyEnabled = false
            isShrinkResources = false
            if (keystoreProps.isNotEmpty()) signingConfig = signingConfigs.getByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA",
                "META-INF/versions/9/module-info.class", "module-info.class", "META-INF/INDEX.LIST", "META-INF/*.kotlin_module",
            )
            pickFirsts += setOf("META-INF/services/javax.xml.stream.XMLInputFactory", "META-INF/services/javax.xml.stream.XMLOutputFactory", "META-INF/services/javax.xml.stream.XMLEventFactory")
        }
        jniLibs { useLegacyPackaging = true }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
        )
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:design"))
    implementation(project(":core:database"))
    implementation(project(":core:storage"))
    implementation(project(":core:navigation"))
    implementation(project(":core:file-engine"))
    implementation(project(":feature:home"))
    implementation(project(":feature:files"))
    implementation(project(":feature:document"))
    implementation(project(":feature:spreadsheet"))
    implementation(project(":feature:presentation"))
    implementation(project(":feature:pdf"))
    implementation(project(":feature:archive"))
    implementation(project(":feature:settings"))
    implementation(libs.navigation.compose)
    implementation(libs.lifecycle.process)
}
