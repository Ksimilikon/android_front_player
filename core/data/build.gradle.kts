// repositories over the core: library, playback, import / export. Every core
// call goes through one background thread (the core is a global mutex anyway).
plugins {
    id("dream.android.library")
}

dependencies {
    if (withMods) {
        implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
        implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
    }
    api(project(":core:model"))
    implementation(project(":core:ffi"))
    implementation(project(":lib:common"))
    implementation(project(":lib:covers"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
}

extensions.configure<com.android.build.api.dsl.LibraryExtension> {
    sourceSets["main"].kotlin.srcDir(if (withMods) "src/withMods/kotlin" else "src/withoutMods/kotlin")
    if (withMods) defaultConfig.consumerProguardFiles("src/withMods/consumer-rules.pro")
}
