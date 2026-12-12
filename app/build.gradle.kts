plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
val releaseStorePath = providers.environmentVariable("SONY_RELEASE_STORE_FILE").orNull
val releaseStorePassword = providers.environmentVariable("SONY_RELEASE_STORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("SONY_RELEASE_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("SONY_RELEASE_KEY_PASSWORD").orNull?.takeIf { it.isNotBlank() }
val releaseCredentials = listOf(releaseStorePath, releaseStorePassword, releaseKeyAlias)
val releaseSigningConfigured = releaseCredentials.all { !it.isNullOrBlank() }
val releaseSigningDisabled = releaseCredentials.all { it == null } && releaseKeyPassword == null
require(releaseSigningConfigured || releaseSigningDisabled) {
    "Set SONY_RELEASE_STORE_FILE, SONY_RELEASE_STORE_PASSWORD and SONY_RELEASE_KEY_ALIAS together, or leave them unset. " +
        "SONY_RELEASE_KEY_PASSWORD defaults to SONY_RELEASE_STORE_PASSWORD."
}
android {
    namespace = "io.github.oescal.sonydevicecenter"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig {
        applicationId = "io.github.oescal.sonydevicecenter"
        minSdk = 31
        targetSdk = 37
        versionCode = rootProject.extra["sonyVersionCode"] as Int
        versionName = rootProject.extra["sonyVersionName"] as String
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = rootProject.file(requireNotNull(releaseStorePath))
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword ?: releaseStorePassword
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}
abstract class GenerateLicenseAssets : DefaultTask() {
    @get:InputFiles abstract val notices: ConfigurableFileCollection
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty
    @TaskAction fun generate() {
        val directory = outputDirectory.get().asFile.apply { mkdirs() }
        notices.files.forEach { it.copyTo(directory.resolve(it.name), overwrite = true) }
    }
}
val generateLicenseAssets = tasks.register<GenerateLicenseAssets>("generateLicenseAssets") {
    notices.from(rootProject.file("LICENSE"), rootProject.file("THIRD_PARTY_NOTICES.md"),
        rootProject.file("docs/licenses/NULLPOINT-LICENSE.txt"), rootProject.file("docs/licenses/NULLPOINT-NOTICE.txt"))
    outputDirectory.set(layout.buildDirectory.dir("generated/licenseAssets"))
}
androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(generateLicenseAssets, GenerateLicenseAssets::outputDirectory)
}
tasks.withType<Test>().configureEach {
    val testHome = layout.buildDirectory.dir("test-home").get().asFile
    systemProperty("user.home", testHome.absolutePath)
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
    doFirst { testHome.mkdirs() }
}
dependencies {
    implementation(project(":wear-shared"))
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    // Play services brings Fragment 1.0 transitively; ActivityResult requires modern Fragment.
    implementation("androidx.fragment:fragment:1.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")
    implementation(project(":sony-protocol"))
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation(platform("androidx.compose:compose-bom:2026.12.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.18.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.12.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
