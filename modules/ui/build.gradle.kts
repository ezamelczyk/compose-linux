composeLinuxModule(
    "ui/ui",
    listOf(
        "skikoMain" to listOf("commonMain"),
        "nonJvmMain" to listOf("skikoMain"),
        "nativeMain" to listOf("nonJvmMain"),
    ),
    optIns =
        listOf(
            "androidx.compose.ui.ExperimentalComposeUiApi",
            "androidx.compose.ui.InternalComposeUiApi",
        ),
) { set ->
    when (set) {
        "commonMain" -> {
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:${V.coroutines}")
            api("androidx.annotation:annotation:${V.annotation}")
            implementation("androidx.collection:collection:${V.collection}")
            implementation("androidx.compose.runtime:runtime:${V.runtime}")
            api("androidx.compose.runtime:runtime-retain:${V.runtime}")
            api("androidx.compose.runtime:runtime-saveable:${V.runtime}")
            api(project(":ui-geometry"))
            api(project(":ui-graphics"))
            api(project(":ui-text"))
            api(project(":ui-unit"))
            api(project(":ui-util"))
            api("androidx.lifecycle:lifecycle-runtime-compose:${V.lifecycle}")
            api("androidx.savedstate:savedstate-compose:${V.savedstate}")
        }
        "skikoMain" -> {
            api("org.jetbrains.skiko:skiko:${V.skiko}")
            implementation("org.jetbrains.kotlinx:atomicfu:${V.atomicfu}")
            implementation("androidx.navigationevent:navigationevent-compose:${V.navigationevent}")
            implementation("androidx.lifecycle:lifecycle-viewmodel-compose:${V.lifecycle}")
            implementation("androidx.lifecycle:lifecycle-viewmodel-savedstate:${V.lifecycle}")
        }
        "nonJvmMain" -> {
            implementation(project(":ui-backhandler"))
            implementation("androidx.lifecycle:lifecycle-viewmodel:${V.lifecycle}")
            implementation("androidx.lifecycle:lifecycle-viewmodel-savedstate:${V.lifecycle}")
        }
    }
}

cwlInterop()
