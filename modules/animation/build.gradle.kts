composeLinuxModule(
    "animation/animation",
    listOf(
        "nonAndroidMain" to listOf("commonMain"),
        "nonJvmMain" to listOf("nonAndroidMain"),
        "nativeMain" to listOf("nonJvmMain"),
    ),
) { set ->
    when (set) {
        "commonMain" -> {
            api(project(":animation-core"))
            api(project(":foundation-layout"))
            api("androidx.compose.runtime:runtime:${V.runtime}")
            api(project(":ui-geometry"))
            implementation(project(":ui"))
            implementation(project(":ui-util"))
            implementation(project(":ui-graphics"))
            implementation("androidx.collection:collection:${V.collection}")
        }
    }
}
