// UI-independent helpers: formatting, search, list moves.
plugins {
    id("dream.android.library")
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation("androidx.compose.runtime:runtime")
    implementation(project(":core:model"))
    testImplementation(libs.kotlin.test)
}
