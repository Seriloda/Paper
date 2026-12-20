plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
// Routes, the Navigator contract, and the shared editor session/chrome (open → edit → save flow)
// used by every editor feature module.
android {
    namespace = "com.paper.core.navigation"
    buildFeatures { compose = true }
}
dependencies {
    api(project(":core:common"))
    api(project(":core:design"))
    api(project(":core:storage"))
    api(project(":core:file-engine"))
}
