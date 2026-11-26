composeLinuxModule(
    "ui/ui-unit",
    listOf(
        "nonAndroidMain" to listOf("commonMain"),
        "nonJvmMain" to listOf("nonAndroidMain"),
        "nativeMain" to listOf("nonJvmMain"),
    ),
) { set ->
    when (set) {
        "commonMain" -> {
            api("androidx.annotation:annotation:${V.annotation}")
            api(project(":ui-geometry"))
            implementation("androidx.collection:collection:${V.collection}")
            implementation("androidx.compose.runtime:runtime:${V.runtime}")
            implementation(project(":ui-util"))
        }
        "nonJvmMain" -> implementation("org.jetbrains.kotlinx:atomicfu:${V.atomicfu}")
    }
}
