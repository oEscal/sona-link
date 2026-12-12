plugins { id("com.android.application"); id("org.jetbrains.kotlin.plugin.compose") }
android {
    namespace = "io.github.oescal.sonydevicecenter.wear"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig {
        applicationId = "io.github.oescal.sonydevicecenter"
        minSdk = 30
        targetSdk = 37
        versionCode = rootProject.extra["sonyVersionCode"] as Int
        versionName = rootProject.extra["sonyVersionName"] as String
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    val path = providers.environmentVariable("SONY_RELEASE_STORE_FILE").orNull
    val password = providers.environmentVariable("SONY_RELEASE_STORE_PASSWORD").orNull
    val alias = providers.environmentVariable("SONY_RELEASE_KEY_ALIAS").orNull
    if (path != null && password != null && alias != null) signingConfigs.create("release") {
        storeFile = rootProject.file(path); storePassword = password; keyAlias = alias
        keyPassword = providers.environmentVariable("SONY_RELEASE_KEY_PASSWORD").orNull?.takeIf { it.isNotBlank() } ?: password
    }
    buildTypes { release {
        isMinifyEnabled = true
        isShrinkResources = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        signingConfig = signingConfigs.findByName("release")
    } }
    testOptions { unitTests.isIncludeAndroidResources = true }
}
abstract class WearLicenseAssets : DefaultTask() {
    @get:InputFiles abstract val notices: ConfigurableFileCollection
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty
    @TaskAction fun generate() { val dir=outputDirectory.get().asFile.apply { mkdirs() }; notices.files.forEach { it.copyTo(dir.resolve(it.name),true) } }
}
val licenseAssets=tasks.register<WearLicenseAssets>("generateLicenseAssets") {
    notices.from(rootProject.file("LICENSE"),rootProject.file("THIRD_PARTY_NOTICES.md"),
        rootProject.file("docs/licenses/NULLPOINT-LICENSE.txt"),rootProject.file("docs/licenses/NULLPOINT-NOTICE.txt"))
    outputDirectory.set(layout.buildDirectory.dir("generated/licenseAssets"))
}
androidComponents.onVariants { it.sources.assets?.addGeneratedSourceDirectory(licenseAssets,WearLicenseAssets::outputDirectory) }
tasks.withType<Test>().configureEach {
    val home=layout.buildDirectory.dir("test-home").get().asFile
    systemProperty("user.home",home.absolutePath)
    systemProperty("robolectric.dependency.repo.url","https://repo.maven.apache.org/maven2")
    doFirst { home.mkdirs() }
}
dependencies {
    implementation(project(":wear-shared"))
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.wear.compose:compose-foundation:1.7.2")
    implementation("androidx.wear.compose:compose-material3:1.7.2")
    implementation("androidx.wear.compose:compose-navigation:1.7.2")
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    implementation("androidx.fragment:fragment:1.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")
    implementation("androidx.compose.remote:remote-creation-compose:1.0.0-alpha25")
    implementation("androidx.compose.remote:remote-core:1.0.0-alpha25")
    implementation("androidx.glance.wear:wear:1.0.0-alpha24")
    implementation("androidx.glance.wear:wear-core:1.0.0-alpha24")
    implementation("androidx.wear.compose.remote:remote-material3:1.0.0-alpha17")
    implementation("androidx.compose.remote:remote-tooling-preview:1.0.0-alpha25")
    implementation("androidx.glance.wear:wear-tooling-preview:1.0.0-alpha24")
    implementation("androidx.wear.compose:compose-ui-tooling:1.7.2")
    implementation("androidx.wear.tiles:tiles-tooling-preview:1.6.2")
    debugImplementation("androidx.wear.tiles:tiles-renderer:1.6.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.12.00"))
    androidTestImplementation("androidx.test:runner:1.7.0")
}
