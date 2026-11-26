import org.gradle.api.Project
import org.gradle.api.tasks.Exec
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

/**
 * Builds platform/native (the Wayland + EGL glue) into a static library and exposes it to the
 * linuxX64 main compilation as the `cwl` cinterop package. The static library and its linker flags
 * travel inside the cinterop klib, so consumers need no extra setup.
 */
fun Project.cwlInterop() {
    val nativeDir = rootProject.file("platform/native")
    val outDir = layout.buildDirectory.dir("cwl").get().asFile
    val buildCwl =
        tasks.register<Exec>("buildCwl") {
            inputs.dir(nativeDir)
            outputs.dir(outDir)
            commandLine(nativeDir.resolve("build.sh").absolutePath, outDir.absolutePath)
        }
    val kotlin = extensions.getByType<KotlinMultiplatformExtension>()
    kotlin.targets.withType(KotlinNativeTarget::class.java).configureEach {
        compilations.getByName("main").cinterops.create("cwl") {
            definitionFile.set(nativeDir.resolve("cwl.def"))
            includeDirs(nativeDir)
            extraOpts("-libraryPath", outDir.absolutePath)
        }
    }
    tasks.matching { it.name.startsWith("cinteropCwl") }.configureEach { dependsOn(buildCwl) }
}
