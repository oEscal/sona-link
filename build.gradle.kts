plugins {
    id("com.android.application") version "9.5.3" apply false
    kotlin("jvm") version "2.2.10" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10" apply false
    kotlin("plugin.serialization") version "2.2.10" apply false
}
extra["sonyVersionCode"] = 1
extra["sonyVersionName"] = "0.1.0"
