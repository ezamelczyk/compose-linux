composeLinuxModule(
    "ui/ui-util",
    listOf(
        "nonJvmMain" to listOf("commonMain"),
        "nativeMain" to listOf("nonJvmMain"),
    ),
) { set ->
    when (set) {
        "commonMain" -> {
            implementation("androidx.collection:collection:${V.collection}")
            implementation("androidx.compose.runtime:runtime:${V.runtime}")
        }
    }
}
