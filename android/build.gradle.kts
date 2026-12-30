// AGP 9 включает поддержку Kotlin «из коробки»; отдельный kotlin-android не нужен.
plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
