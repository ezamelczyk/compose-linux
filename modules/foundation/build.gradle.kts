composeLinuxModule(
    "foundation/foundation",
    listOf(
        "skikoMain" to listOf("commonMain"),
        "nonJvmMain" to listOf("skikoMain"),
        "nativeMain" to listOf("nonJvmMain"),
    ),
    optIns =
        listOf(
            "androidx.compose.foundation.ExperimentalFoundationApi",
            "androidx.compose.ui.ExperimentalComposeUiApi",
            "androidx.compose.ui.InternalComposeUiApi",
        ),
) { set ->
    when (set) {
        "commonMain" -> {
            api("androidx.collection:collection:${V.collection}")
            api(project(":animation"))
            api("androidx.compose.runtime:runtime:${V.runtime}")
            api(project(":ui"))
            implementation(project(":ui-text"))
            implementation(project(":ui-util"))
            implementation(project(":foundation-layout"))
            implementation("androidx.navigationevent:navigationevent-compose:${V.navigationevent}")
        }
        "skikoMain" -> {
            api("org.jetbrains.skiko:skiko:${V.skiko}")
            implementation("org.jetbrains.kotlinx:atomicfu:${V.atomicfu}")
        }
    }
}
