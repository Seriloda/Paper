plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
}
android { namespace = "com.paper.core.database" }
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
dependencies {
    api(project(":core:common"))
    api(libs.room.runtime)
    api(libs.room.ktx)
    ksp(libs.room.compiler)
}