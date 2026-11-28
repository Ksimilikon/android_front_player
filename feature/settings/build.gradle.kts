// contents of the bottom sheet: import / export, library, playback settings.
plugins {
    id("dream.android.feature")
}

extensions.configure<com.android.build.api.dsl.LibraryExtension> {
    sourceSets["main"].kotlin.srcDir(if (withMods) "src/withMods/kotlin" else "src/withoutMods/kotlin")
}
