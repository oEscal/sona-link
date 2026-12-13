plugins { kotlin("jvm") }
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}
dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    testImplementation(kotlin("test-junit"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}

tasks.register<JavaExec>("firmwareCatalogue") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.oescal.sony.protocol.PublishCatalogueKt")
    args(layout.buildDirectory.file("sony.xml").get().asFile,
         layout.buildDirectory.file("firmware.txt").get().asFile)
}
