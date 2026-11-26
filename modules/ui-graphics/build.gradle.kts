composeLinuxModule(
    "ui/ui-graphics",
    listOf(
        "skikoMain" to listOf("commonMain"),
        "skikoExcludingWebMain" to listOf("skikoMain"),
        "nonJvmMain" to listOf("skikoMain"),
        "nativeMain" to listOf("nonJvmMain", "skikoExcludingWebMain"),
    ),
) { set ->
    when (set) {
        "commonMain" -> {
            api("androidx.annotation:annotation:${V.annotation}")
            api(project(":ui-unit"))
            implementation("androidx.compose.runtime:runtime:${V.runtime}")
            implementation(project(":ui-util"))
            implementation("androidx.collection:collection:${V.collection}")
        }
        "skikoMain" -> api("org.jetbrains.skiko:skiko:${V.skiko}")
    }
}
