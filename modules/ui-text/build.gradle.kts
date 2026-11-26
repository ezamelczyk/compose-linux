composeLinuxModule(
    "ui/ui-text",
    listOf(
        "skikoMain" to listOf("commonMain"),
        "nonJvmMain" to listOf("skikoMain"),
        "nativeMain" to listOf("nonJvmMain"),
    ),
    optIns = listOf("androidx.compose.ui.text.ExperimentalTextApi"),
) { set ->
    when (set) {
        "commonMain" -> {
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:${V.coroutines}")
            api(project(":ui-graphics"))
            api(project(":ui-unit"))
            implementation("androidx.compose.runtime:runtime:${V.runtime}")
            implementation("androidx.compose.runtime:runtime-saveable:${V.runtime}")
            implementation(project(":ui-util"))
            implementation("androidx.collection:collection:${V.collection}")
        }
        "skikoMain" -> {
            api("org.jetbrains.skiko:skiko:${V.skiko}")
            implementation("org.jetbrains.kotlinx:atomicfu:${V.atomicfu}")
        }
    }
}
