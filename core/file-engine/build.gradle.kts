plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}
android {
    namespace = "com.paper.core.engine"
    defaultConfig { consumerProguardFiles("consumer-rules.pro") }
    testOptions { unitTests.isReturnDefaultValues = true }
}
dependencies {
    api(project(":core:common"))
    api(libs.poi)
    api(libs.poi.ooxml) {
        exclude(group = "org.apache.poi", module = "poi-ooxml-lite")
    }
    api(libs.poi.ooxml.full)
    api(libs.poi.scratchpad)
    api(libs.pdfbox.android)
    api(libs.commons.compress)
    api(libs.xz)
    api(libs.zip4j)
    api(libs.sevenzip.android)
    api(libs.stax.api)
    api(libs.aalto.xml)
    testImplementation(libs.junit)
}