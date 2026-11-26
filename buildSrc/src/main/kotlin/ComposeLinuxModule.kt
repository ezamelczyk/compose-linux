import org.gradle.api.Project
import org.gradle.kotlin.dsl.getByType
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinDependencyHandler
import org.jetbrains.kotlin.gradle.plugin.KotlinSourceSet
import java.io.File

/** Versions of the androidx artifacts that JetBrains' Compose 1.12.2 redirects to. */
object V {
    const val runtime = "1.12.1"
    const val collection = "1.5.0"
    const val annotation = "1.9.1"
    const val lifecycle = "2.11.0"
    const val savedstate = "1.4.0"
    const val navigationevent = "1.1.0"
    const val skiko = "0.150.2"
    const val coroutines = "1.10.2"
    const val atomicfu = "0.29.0"
}

/** Root of the JetBrains/compose-multiplatform-core checkout (git submodule `upstream`, tag v1.12.2). */
val Project.upstream: File
    get() = File((findProperty("compose.upstream") as String?) ?: "${rootDir}/upstream")

/**
 * Builds an upstream Compose module for linuxX64 only.
 *
 * @param path        module path under `compose/`, e.g. "ui/ui-text"
 * @param hierarchy   upstream intermediate source sets, each with its parents (in dependency order);
 *                    `commonMain` is implicit. `linuxX64Main` depends on [linuxParents].
 * @param linuxParents upstream source sets the Linux leaf depends on (normally "nativeMain").
 *
 * Linux-specific code (the counterpart of upstream `macosMain`/`darwinMain`) lives in
 * `<project>/src/linuxX64Main/kotlin` of this repository.
 */
fun Project.composeLinuxModule(
    path: String,
    hierarchy: List<Pair<String, List<String>>>,
    linuxParents: List<String> = listOf("nativeMain"),
    optIns: List<String> = emptyList(),
    dependencies: KotlinDependencyHandler.(sourceSet: String) -> Unit = {},
) {
    pluginManager.apply("org.jetbrains.kotlin.multiplatform")
    pluginManager.apply("org.jetbrains.kotlin.plugin.compose")
    pluginManager.apply("maven-publish")
    group = "dev.haze.compose"
    version = "1.12.2-linux1"
    val kotlin = extensions.getByType<KotlinMultiplatformExtension>()
    val moduleDir = upstream.resolve("compose/$path")
    require(moduleDir.isDirectory) { "Upstream module not found: $moduleDir" }

    kotlin.applyDefaultHierarchyTemplate { } // empty template: we wire everything by hand
    kotlin.linuxX64()
    kotlin.compilerOptions {
        freeCompilerArgs.addAll("-Xexpect-actual-classes", "-Xskip-prerelease-check")
        optIn.addAll("kotlin.experimental.ExperimentalNativeApi", "kotlinx.cinterop.ExperimentalForeignApi")
        optIn.addAll(optIns)
    }

    val sets = kotlin.sourceSets
    // A file at <project>/src/<set>/kotlin/<path> replaces upstream src/<set>/kotlin/<path>.
    fun upstreamSources(set: KotlinSourceSet, name: String) {
        val dir = moduleDir.resolve("src/$name/kotlin")
        val local = projectDir.resolve("src/$name/kotlin")
        if (dir.isDirectory) {
            set.kotlin.srcDir(dir)
            if (local.isDirectory && name != "linuxX64Main") {
                val overridden = local.walkTopDown().filter { it.isFile }
                    .map { it.relativeTo(local).path }.toSet()
                if (overridden.isNotEmpty()) set.kotlin.exclude { element ->
                    element.file.startsWith(dir) && element.file.relativeTo(dir).path in overridden
                }
            }
        }
        if (local.isDirectory && name != "linuxX64Main") set.kotlin.srcDir(local)
        val res = moduleDir.resolve("src/$name/resources")
        if (res.isDirectory) set.resources.srcDir(res)
    }
    val common = sets.getByName("commonMain")
    upstreamSources(common, "commonMain")
    common.dependencies { dependencies("commonMain") }

    for ((name, parents) in hierarchy) {
        val set = sets.maybeCreate(name)
        parents.forEach { set.dependsOn(sets.getByName(it)) }
        upstreamSources(set, name)
        set.dependencies { dependencies(name) }
    }
    val linux = sets.getByName("linuxX64Main")
    linuxParents.forEach { linux.dependsOn(sets.getByName(it)) }
    linux.dependencies { dependencies("linuxX64Main") }
}
