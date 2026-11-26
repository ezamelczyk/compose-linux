/*
 * Copyright 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package androidx.compose.ui.input.pointer

/** A cursor from the wp_cursor_shape_v1 protocol; [shape] is a cwl_cursor value. */
internal data class LinuxCursor(val shape: Int) : PointerIcon

internal actual val pointerIconDefault: PointerIcon = LinuxCursor(1)
internal actual val pointerIconCrosshair: PointerIcon = LinuxCursor(8)
internal actual val pointerIconText: PointerIcon = LinuxCursor(9)
internal actual val pointerIconHand: PointerIcon = LinuxCursor(4)
