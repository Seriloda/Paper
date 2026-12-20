plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
android {
    namespace = "com.paper.feature.presentation"
    buildFeatures { compose = true }
}
dependencies {
    implementation(project(":core:design"))
    implementation(project(":core:storage"))
    implementation(project(":core:navigation"))
    implementation(project(":core:file-engine"))
    implementation(libs.navigation.compose)
}