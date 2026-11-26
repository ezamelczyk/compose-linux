plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
}

kotlin {
    linuxX64 { binaries.executable { entryPoint = "hello.main" } }
    sourceSets {
        linuxX64Main.dependencies {
            implementation(project(":foundation"))
            implementation(project(":ui"))
            implementation(project(":animation"))
        }
    }
}
