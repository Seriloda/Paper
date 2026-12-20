plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}
android { namespace = "com.paper.core.storage" }
dependencies {
    api(project(":core:common"))
    api(project(":core:database"))
    api(libs.datastore.preferences)
    api(libs.work.runtime)
    testImplementation(libs.junit)
}