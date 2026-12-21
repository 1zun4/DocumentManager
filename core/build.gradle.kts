plugins {
    id("documents.jvm")
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    api(libs.okhttp)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.smbj)
    testImplementation(libs.pdfbox)
    testImplementation(libs.kotlinx.coroutines.test)
}
