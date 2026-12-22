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

tasks.register<JavaExec>("evaluate") {
    description = "Counts right, wrong and empty details for letters in JSON lines: --args=\"letters.jsonl\""
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "net.ccbluex.documentmanager.sorting.EvaluationKt"
}
