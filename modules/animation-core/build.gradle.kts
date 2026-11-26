composeLinuxModule(
    "animation/animation-core",
    listOf(
        "jbMain" to listOf("commonMain"),
        "nonJvmMain" to listOf("jbMain"),
        "nativeMain" to listOf("nonJvmMain"),
    ),
) { set ->
    when (set) {
        "commonMain" -> {
            implementation("androidx.compose.runtime:runtime:${V.runtime}")
            implementation(project(":ui"))
            implementation(project(":ui-unit"))
            implementation(project(":ui-graphics"))
            implementation(project(":ui-util"))
            implementation("androidx.collection:collection:${V.collection}")
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:${V.coroutines}")
        }
        "nonJvmMain" -> implementation("org.jetbrains.kotlinx:atomicfu:${V.atomicfu}")
    }
}
