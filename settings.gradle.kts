pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
}

rootProject.name = "compose-linux"

val modules =
    listOf(
        "ui-util",
        "ui-geometry",
        "ui-unit",
        "ui-graphics",
        "ui-text",
        "ui-backhandler",
        "ui",
        "animation-core",
        "animation",
        "foundation-layout",
        "foundation",
    )

for (m in modules) {
    include(":$m")
    project(":$m").projectDir = file("modules/$m")
}

include(":samples:hello")
