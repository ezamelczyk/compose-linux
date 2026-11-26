composeLinuxModule(
    "foundation/foundation-layout",
    listOf(
        "skikoMain" to listOf("commonMain"),
        "nonJvmMain" to listOf("skikoMain"),
        "nativeMain" to listOf("nonJvmMain"),
    ),
) { set ->
    when (set) {
        "commonMain" -> {
            api(project(":ui"))
            implementation("androidx.compose.runtime:runtime:${V.runtime}")
            implementation(project(":ui-util"))
            implementation(project(":ui-unit"))
            implementation("androidx.collection:collection:${V.collection}")
        }
    }
}
