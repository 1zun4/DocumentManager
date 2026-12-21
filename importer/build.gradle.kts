plugins {
    id("documents.jvm")
    application
}

dependencies {
    implementation(project(":core"))
}

application {
    mainClass = "net.ccbluex.documentmanager.importer.MainKt"
}
