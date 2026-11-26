composeLinuxModule(
    "ui/ui-geometry",
    listOf(
        "nonJvmMain" to listOf("commonMain"),
        "nativeMain" to listOf("nonJvmMain"),
    ),
) { set ->
    when (set) {
        "commonMain" -> {
            implementation("androidx.compose.runtime:runtime:${V.runtime}")
            implementation(project(":ui-util"))
        }
    }
}
