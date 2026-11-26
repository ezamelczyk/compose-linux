# compose-linux

Compose Multiplatform UI for **Kotlin/Native `linuxX64`**: native Wayland windows, no JVM, no X11.

JetBrains publishes Compose's runtime for Linux native, but not the UI layers (`ui`, `foundation`,
`animation`, …). This project builds those layers from the official sources for `linuxX64`
and adds the missing platform layer, the same way the experimental macOS native target works.

| Piece | Source |
|---|---|
| Compose `ui-*`, `animation*`, `foundation*` | [JetBrains/compose-multiplatform-core](https://github.com/JetBrains/compose-multiplatform-core) `v1.12.2`, a git submodule at `upstream/`, compiled unchanged |
| Runtime, collection, lifecycle, savedstate | androidx artifacts that already ship `linuxX64` |
| Skia | Skiko 0.150.2 `linuxX64` |
| Window, input, GL, clipboard, main loop | this repo (`platform/native` + `modules/*/src/linuxX64Main`) |

## How it fits together

- **`platform/native`**: `cwl`, a small C library over `libwayland-client`, `xdg-shell`,
  server-side decorations, fractional scaling (`wp_fractional_scale_v1` + `wp_viewporter`),
  `wp_cursor_shape_v1`, `xkbcommon` (keymaps, key repeat), the clipboard, and EGL. It is
  bound to Kotlin with cinterop, and the static library travels inside the `ui` klib.
- **`cwl_gl.c`**: Skiko's Linux klib only has Skia's GLX GL loader. The linker's `--wrap`
  sends `GrGLMakeNativeInterface()` to an EGL-backed version, so `DirectContext.makeGL()` works on Wayland.
- **`modules/<name>`**: one Gradle project per Compose module.
  - `buildSrc/ComposeLinuxModule.kt` points each one at the upstream source sets (`commonMain → skikoMain → nonJvmMain → nativeMain`) and adds `linuxX64Main`.
  - `linuxX64Main` is the port of upstream `macosMain`/`darwinMain`: evdev key codes, xdg-open, Wayland clipboard, scroll config, locale from `$LANG`, and so on.
  - A file at `modules/<m>/src/<set>/kotlin/<path>` replaces the upstream file with the same path. This is only used for `ui`'s `Actuals.nonJvm.kt`, because `Dispatchers.Main` doesn't exist on Linux.
- **`androidx.compose.ui.window`**: the app-facing API, modelled on the desktop target:

```kotlin
fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "Hello", state = rememberWindowState()) {
        BasicText("Hello from native Wayland")
    }
}
```

  `Window` supports `visible`, `WindowPlacement.Floating/Maximized/Fullscreen`, `appId`,
  `onPreviewKeyEvent`/`onKeyEvent`, and `LocalWindowInfo` (focus, size).
  `LinuxMainDispatcher` is the UI-thread dispatcher. Rendering is paced by compositor
  frame callbacks, so a hidden window or a powered-off screen costs nothing.

## Build

The upstream Compose sources are a shallow git submodule:

```sh
git clone --recurse-submodules git@github.com:ezamelczyk/compose-linux.git
# or, in an existing clone:
git submodule update --init --depth 1
```

It also needs these system packages, for headers and linking: wayland, wayland-protocols (vendored in `platform/protocols`), mesa (EGL/GL), libxkbcommon and fontconfig.

```sh
./gradlew :samples:hello:linkDebugExecutableLinuxX64     # sample app
samples/hello/build/bin/linuxX64/debugExecutable/hello.kexe
./gradlew publishToMavenLocal                            # dev.haze.compose:*:1.12.2-linux1
```

Set `COMPOSE_LINUX_DEBUG=1` to trace frames and the event loop.

## Repo rules

`./gradlew check` must pass before pushing:

- **Formatting:** [Spotless](https://github.com/diffplug/spotless) with
  [ktfmt](https://github.com/facebook/ktfmt), kotlinlang style. Run `./gradlew spotlessApply` to fix it.
- **Static analysis:** [detekt](https://detekt.dev) 2.0 (alpha), using the defaults plus
  `config/detekt/detekt.yml`.

Both cover only this repository's own Kotlin: `modules/*/src/linuxX64Main`, `samples` and `buildSrc`. They never
touch `upstream/`. Replacements of upstream files (`modules/*/src/<other set>/…`) are also left alone, so they
stay easy to diff against upstream.

## Not done yet

- Text input methods (IME/compose sequences beyond what xkbcommon gives per key).
- Drag and drop.
- Accessibility.
- Several windows sharing one Wayland connection (each window currently opens its own).
- `linuxArm64`.
- Touch input.
- Window icons.
- Non-text clipboard data.
