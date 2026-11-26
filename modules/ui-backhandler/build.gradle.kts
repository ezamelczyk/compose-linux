composeLinuxModule(
    "ui/ui-backhandler",
    listOf(
        "jbMain" to listOf("commonMain"),
        "nativeMain" to listOf("jbMain"),
    ),
) { set ->
    when (set) {
        "commonMain" -> {
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:${V.coroutines}")
            implementation("androidx.annotation:annotation:${V.annotation}")
            implementation("androidx.compose.runtime:runtime:${V.runtime}")
            implementation(project(":ui-util"))
        }
        "jbMain" ->
            implementation("androidx.navigationevent:navigationevent-compose:${V.navigationevent}")
    }
}
