/*
 * cwl — minimal Wayland + EGL window layer for Compose on Linux native. See cwl.h.
 */
#define _GNU_SOURCE
#include "cwl.h"

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GL/gl.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/input-event-codes.h>
#include <math.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/mman.h>
#include <time.h>
#include <unistd.h>
#include <wayland-client.h>
#include <wayland-egl.h>
#include <xkbcommon/xkbcommon.h>

#include "gen/cursor-shape-v1-client-protocol.h"
#include "gen/fractional-scale-v1-client-protocol.h"
#include "gen/viewporter-client-protocol.h"
#include "gen/xdg-decoration-unstable-v1-client-protocol.h"
#include "gen/xdg-shell-client-protocol.h"

#define QUEUE_CAP 1024

struct cwl_window {
    struct wl_display *display;
    struct wl_registry *registry;
    struct wl_compositor *compositor;
    struct xdg_wm_base *wm_base;
    struct wl_seat *seat;
    struct wl_pointer *pointer;
    struct wl_keyboard *keyboard;
    struct zxdg_decoration_manager_v1 *decoration_manager;
    struct wp_fractional_scale_manager_v1 *fractional_manager;
    struct wp_viewporter *viewporter;
    struct wp_cursor_shape_manager_v1 *cursor_manager;
    struct wl_data_device_manager *data_manager;

    struct wl_surface *surface;
    struct xdg_surface *xdg_surface;
    struct xdg_toplevel *toplevel;
    struct zxdg_toplevel_decoration_v1 *decoration;
    struct wp_fractional_scale_v1 *fractional;
    struct wp_viewport *viewport;
    struct wp_cursor_shape_device_v1 *cursor_device;
    struct wl_data_device *data_device;
    struct wl_data_offer *selection_offer;
    struct wl_data_source *own_source;
    char *own_clipboard;
    struct wl_callback *frame_callback;

    EGLDisplay egl_display;
    EGLContext egl_context;
    EGLSurface egl_surface;
    EGLConfig egl_config;
    struct wl_egl_window *egl_window;

    int width, height;              /* logical */
    int pending_width, pending_height;
    uint32_t pending_states;
    uint32_t states;
    double scale;                   /* fractional or integer */
    int integer_scale;              /* from wl_surface.preferred_buffer_scale */
    int egl_w, egl_h;
    int configured;

    /* pointer */
    uint32_t pointer_serial;
    double px, py;
    int cursor_shape;
    double axis_x, axis_y;
    int axis_discrete;
    int axis_pending;

    /* keyboard */
    struct xkb_context *xkb;
    struct xkb_keymap *keymap;
    struct xkb_state *xkb_state;
    uint32_t mods;
    int32_t repeat_rate, repeat_delay;
    uint32_t repeat_key;
    uint64_t repeat_next_ms;
    uint32_t keyboard_serial;
    uint32_t last_serial;

    int wake_fd;
    cwl_event queue[QUEUE_CAP];
    int q_head, q_len;
};

static char last_error[256];
const char *cwl_last_error(void) { return last_error; }
static void set_error(const char *fmt, const char *detail) {
    snprintf(last_error, sizeof last_error, fmt, detail ? detail : "");
}

static uint64_t now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static cwl_event *push(cwl_window *w, int type) {
    if (w->q_len == QUEUE_CAP) {
        /* Drop the oldest event rather than blocking. */
        w->q_head = (w->q_head + 1) % QUEUE_CAP;
        w->q_len--;
    }
    cwl_event *e = &w->queue[(w->q_head + w->q_len) % QUEUE_CAP];
    w->q_len++;
    memset(e, 0, sizeof *e);
    e->type = type;
    e->mods = w->mods;
    return e;
}

int cwl_next_event(cwl_window *w, cwl_event *out) {
    if (w->q_len == 0) return 0;
    *out = w->queue[w->q_head];
    w->q_head = (w->q_head + 1) % QUEUE_CAP;
    w->q_len--;
    return 1;
}

static double effective_scale(cwl_window *w) {
    if (w->fractional && w->scale > 0) return w->scale;
    return w->integer_scale > 0 ? w->integer_scale : 1;
}

int cwl_width(cwl_window *w) { return w->width; }
int cwl_height(cwl_window *w) { return w->height; }
double cwl_scale(cwl_window *w) { return effective_scale(w); }
int cwl_buffer_width(cwl_window *w) { return (int)lround(w->width * effective_scale(w)); }
int cwl_buffer_height(cwl_window *w) { return (int)lround(w->height * effective_scale(w)); }

static void apply_buffer_geometry(cwl_window *w) {
    if (w->viewport) {
        wp_viewport_set_destination(w->viewport, w->width, w->height);
    } else {
        wl_surface_set_buffer_scale(w->surface, w->integer_scale > 0 ? w->integer_scale : 1);
    }
}

static void emit_configure(cwl_window *w) {
    apply_buffer_geometry(w);
    cwl_event *e = push(w, CWL_EV_CONFIGURE);
    e->width = w->width;
    e->height = w->height;
    e->scale = effective_scale(w);
    e->flags = w->states;
}

/* ---------- xdg-shell ---------- */

static void wm_base_ping(void *data, struct xdg_wm_base *base, uint32_t serial) {
    (void)data;
    xdg_wm_base_pong(base, serial);
}
static const struct xdg_wm_base_listener wm_base_listener = { wm_base_ping };

static void xdg_surface_configure(void *data, struct xdg_surface *s, uint32_t serial) {
    cwl_window *w = data;
    xdg_surface_ack_configure(s, serial);
    if (w->pending_width > 0) w->width = w->pending_width;
    if (w->pending_height > 0) w->height = w->pending_height;
    w->states = w->pending_states;
    w->configured = 1;
    emit_configure(w);
}
static const struct xdg_surface_listener xdg_surface_listener = { xdg_surface_configure };

static void toplevel_configure(void *data, struct xdg_toplevel *t, int32_t width, int32_t height,
                               struct wl_array *states) {
    (void)t;
    cwl_window *w = data;
    w->pending_width = width;
    w->pending_height = height;
    uint32_t flags = 0;
    uint32_t *state;
    wl_array_for_each(state, states) {
        switch (*state) {
        case XDG_TOPLEVEL_STATE_MAXIMIZED: flags |= CWL_STATE_MAXIMIZED; break;
        case XDG_TOPLEVEL_STATE_FULLSCREEN: flags |= CWL_STATE_FULLSCREEN; break;
        case XDG_TOPLEVEL_STATE_ACTIVATED: flags |= CWL_STATE_ACTIVATED; break;
        case XDG_TOPLEVEL_STATE_RESIZING: flags |= CWL_STATE_RESIZING; break;
        }
    }
    w->pending_states = flags;
}
static void toplevel_close(void *data, struct xdg_toplevel *t) {
    (void)t;
    push(data, CWL_EV_CLOSE);
}
static void toplevel_configure_bounds(void *d, struct xdg_toplevel *t, int32_t w, int32_t h) {
    (void)d; (void)t; (void)w; (void)h;
}
static void toplevel_wm_capabilities(void *d, struct xdg_toplevel *t, struct wl_array *c) {
    (void)d; (void)t; (void)c;
}
static const struct xdg_toplevel_listener toplevel_listener = {
    toplevel_configure, toplevel_close, toplevel_configure_bounds, toplevel_wm_capabilities,
};

/* ---------- scale ---------- */

static void fractional_preferred(void *data, struct wp_fractional_scale_v1 *f, uint32_t scale) {
    (void)f;
    cwl_window *w = data;
    double s = scale / 120.0;
    if (fabs(s - w->scale) > 1e-6) {
        w->scale = s;
        if (w->configured) emit_configure(w);
    }
}
static const struct wp_fractional_scale_v1_listener fractional_listener = { fractional_preferred };

static void surface_enter(void *d, struct wl_surface *s, struct wl_output *o) { (void)d; (void)s; (void)o; }
static void surface_leave(void *d, struct wl_surface *s, struct wl_output *o) { (void)d; (void)s; (void)o; }
static void surface_preferred_scale(void *data, struct wl_surface *s, int32_t factor) {
    (void)s;
    cwl_window *w = data;
    if (factor != w->integer_scale) {
        w->integer_scale = factor;
        if (w->configured && !w->fractional) emit_configure(w);
    }
}
static void surface_preferred_transform(void *d, struct wl_surface *s, uint32_t t) { (void)d; (void)s; (void)t; }
static const struct wl_surface_listener surface_listener = {
    surface_enter, surface_leave, surface_preferred_scale, surface_preferred_transform,
};

/* ---------- frame callbacks ---------- */

static void frame_done(void *data, struct wl_callback *cb, uint32_t time) {
    cwl_window *w = data;
    wl_callback_destroy(cb);
    w->frame_callback = NULL;
    cwl_event *e = push(w, CWL_EV_FRAME);
    e->time_ms = time;
}
static const struct wl_callback_listener frame_listener = { frame_done };

/* ---------- pointer ---------- */

static void apply_cursor(cwl_window *w) {
    if (!w->pointer || !w->pointer_serial) return;
    if (w->cursor_shape == CWL_CURSOR_HIDDEN) {
        wl_pointer_set_cursor(w->pointer, w->pointer_serial, NULL, 0, 0);
    } else if (w->cursor_device) {
        wp_cursor_shape_device_v1_set_shape(w->cursor_device, w->pointer_serial, w->cursor_shape);
    }
}

static void pointer_enter(void *data, struct wl_pointer *p, uint32_t serial, struct wl_surface *s,
                          wl_fixed_t x, wl_fixed_t y) {
    (void)p; (void)s;
    cwl_window *w = data;
    w->pointer_serial = serial;
    w->px = wl_fixed_to_double(x);
    w->py = wl_fixed_to_double(y);
    apply_cursor(w);
    cwl_event *e = push(w, CWL_EV_POINTER_ENTER);
    e->x = w->px;
    e->y = w->py;
}
static void pointer_leave(void *data, struct wl_pointer *p, uint32_t serial, struct wl_surface *s) {
    (void)p; (void)serial; (void)s;
    cwl_window *w = data;
    cwl_event *e = push(w, CWL_EV_POINTER_LEAVE);
    e->x = w->px;
    e->y = w->py;
}
static void pointer_motion(void *data, struct wl_pointer *p, uint32_t time, wl_fixed_t x, wl_fixed_t y) {
    (void)p;
    cwl_window *w = data;
    w->px = wl_fixed_to_double(x);
    w->py = wl_fixed_to_double(y);
    cwl_event *e = push(w, CWL_EV_POINTER_MOTION);
    e->x = w->px;
    e->y = w->py;
    e->time_ms = time;
}
static void pointer_button(void *data, struct wl_pointer *p, uint32_t serial, uint32_t time,
                           uint32_t button, uint32_t state) {
    (void)p;
    cwl_window *w = data;
    w->last_serial = serial;
    cwl_event *e = push(w, CWL_EV_POINTER_BUTTON);
    e->x = w->px;
    e->y = w->py;
    e->button = button;
    e->pressed = state == WL_POINTER_BUTTON_STATE_PRESSED;
    e->time_ms = time;
}
static void pointer_axis(void *data, struct wl_pointer *p, uint32_t time, uint32_t axis, wl_fixed_t value) {
    (void)p; (void)time;
    cwl_window *w = data;
    /* Continuous (touchpad) scroll: 10 logical px per "line". */
    double v = wl_fixed_to_double(value) / 10.0;
    if (axis == WL_POINTER_AXIS_VERTICAL_SCROLL) { if (!w->axis_discrete) w->axis_y += v; }
    else { if (!w->axis_discrete) w->axis_x += v; }
    w->axis_pending = 1;
}
static void pointer_frame(void *data, struct wl_pointer *p) {
    (void)p;
    cwl_window *w = data;
    if (w->axis_pending) {
        cwl_event *e = push(w, CWL_EV_POINTER_AXIS);
        e->x = w->px;
        e->y = w->py;
        e->dx = w->axis_x;
        e->dy = w->axis_y;
        e->flags = w->axis_discrete ? 1 : 0;
    }
    w->axis_x = w->axis_y = 0;
    w->axis_discrete = 0;
    w->axis_pending = 0;
}
static void pointer_axis_source(void *d, struct wl_pointer *p, uint32_t s) { (void)d; (void)p; (void)s; }
static void pointer_axis_stop(void *d, struct wl_pointer *p, uint32_t t, uint32_t a) { (void)d; (void)p; (void)t; (void)a; }
static void pointer_axis_discrete(void *d, struct wl_pointer *p, uint32_t a, int32_t v) { (void)d; (void)p; (void)a; (void)v; }
static void pointer_axis_value120(void *data, struct wl_pointer *p, uint32_t axis, int32_t value120) {
    (void)p;
    cwl_window *w = data;
    if (!w->axis_discrete) { w->axis_x = 0; w->axis_y = 0; }
    w->axis_discrete = 1;
    if (axis == WL_POINTER_AXIS_VERTICAL_SCROLL) w->axis_y += value120 / 120.0;
    else w->axis_x += value120 / 120.0;
    w->axis_pending = 1;
}
static void pointer_axis_relative_direction(void *d, struct wl_pointer *p, uint32_t a, uint32_t dir) {
    (void)d; (void)p; (void)a; (void)dir;
}
static void pointer_warp(void *d, struct wl_pointer *p, wl_fixed_t x, wl_fixed_t y) { (void)d; (void)p; (void)x; (void)y; }
static const struct wl_pointer_listener pointer_listener = {
    pointer_enter, pointer_leave, pointer_motion, pointer_button, pointer_axis, pointer_frame,
    pointer_axis_source, pointer_axis_stop, pointer_axis_discrete, pointer_axis_value120,
    pointer_axis_relative_direction, pointer_warp,
};

/* ---------- keyboard ---------- */

static void keyboard_keymap(void *data, struct wl_keyboard *k, uint32_t format, int32_t fd, uint32_t size) {
    (void)k;
    cwl_window *w = data;
    if (format != WL_KEYBOARD_KEYMAP_FORMAT_XKB_V1) { close(fd); return; }
    char *map = mmap(NULL, size, PROT_READ, MAP_PRIVATE, fd, 0);
    close(fd);
    if (map == MAP_FAILED) return;
    struct xkb_keymap *keymap = xkb_keymap_new_from_string(w->xkb, map, XKB_KEYMAP_FORMAT_TEXT_V1,
                                                           XKB_KEYMAP_COMPILE_NO_FLAGS);
    munmap(map, size);
    if (!keymap) return;
    if (w->xkb_state) xkb_state_unref(w->xkb_state);
    if (w->keymap) xkb_keymap_unref(w->keymap);
    w->keymap = keymap;
    w->xkb_state = xkb_state_new(keymap);
}
static void keyboard_enter(void *data, struct wl_keyboard *k, uint32_t serial, struct wl_surface *s,
                           struct wl_array *keys) {
    (void)k; (void)s; (void)keys;
    cwl_window *w = data;
    w->keyboard_serial = serial;
    push(w, CWL_EV_FOCUS)->pressed = 1;
}
static void keyboard_leave(void *data, struct wl_keyboard *k, uint32_t serial, struct wl_surface *s) {
    (void)k; (void)serial; (void)s;
    cwl_window *w = data;
    w->repeat_key = 0;
    push(w, CWL_EV_FOCUS)->pressed = 0;
}

static void emit_key(cwl_window *w, uint32_t key, int pressed, int repeat, uint32_t time) {
    cwl_event *e = push(w, CWL_EV_KEY);
    e->keycode = key;
    e->pressed = pressed;
    e->repeat = repeat;
    e->time_ms = time;
    if (w->xkb_state) {
        xkb_keycode_t code = key + 8;
        e->keysym = xkb_state_key_get_one_sym(w->xkb_state, code);
        if (pressed) xkb_state_key_get_utf8(w->xkb_state, code, e->text, sizeof e->text);
    }
}

static void keyboard_key(void *data, struct wl_keyboard *k, uint32_t serial, uint32_t time, uint32_t key,
                         uint32_t state) {
    (void)k;
    cwl_window *w = data;
    w->last_serial = serial;
    int pressed = state == WL_KEYBOARD_KEY_STATE_PRESSED;
    emit_key(w, key, pressed, 0, time);
    if (pressed && w->keymap && xkb_keymap_key_repeats(w->keymap, key + 8) && w->repeat_rate > 0) {
        w->repeat_key = key;
        w->repeat_next_ms = now_ms() + (uint64_t)w->repeat_delay;
    } else if (!pressed && key == w->repeat_key) {
        w->repeat_key = 0;
    }
}
static void keyboard_modifiers(void *data, struct wl_keyboard *k, uint32_t serial, uint32_t depressed,
                               uint32_t latched, uint32_t locked, uint32_t group) {
    (void)k; (void)serial;
    cwl_window *w = data;
    if (!w->xkb_state) return;
    xkb_state_update_mask(w->xkb_state, depressed, latched, locked, 0, 0, group);
    uint32_t m = 0;
    if (xkb_state_mod_name_is_active(w->xkb_state, XKB_MOD_NAME_SHIFT, XKB_STATE_MODS_EFFECTIVE) > 0) m |= CWL_MOD_SHIFT;
    if (xkb_state_mod_name_is_active(w->xkb_state, XKB_MOD_NAME_CTRL, XKB_STATE_MODS_EFFECTIVE) > 0) m |= CWL_MOD_CTRL;
    if (xkb_state_mod_name_is_active(w->xkb_state, XKB_MOD_NAME_ALT, XKB_STATE_MODS_EFFECTIVE) > 0) m |= CWL_MOD_ALT;
    if (xkb_state_mod_name_is_active(w->xkb_state, XKB_MOD_NAME_LOGO, XKB_STATE_MODS_EFFECTIVE) > 0) m |= CWL_MOD_META;
    if (xkb_state_mod_name_is_active(w->xkb_state, XKB_MOD_NAME_CAPS, XKB_STATE_MODS_EFFECTIVE) > 0) m |= CWL_MOD_CAPS;
    if (xkb_state_mod_name_is_active(w->xkb_state, XKB_MOD_NAME_NUM, XKB_STATE_MODS_EFFECTIVE) > 0) m |= CWL_MOD_NUM;
    w->mods = m;
}
static void keyboard_repeat_info(void *data, struct wl_keyboard *k, int32_t rate, int32_t delay) {
    (void)k;
    cwl_window *w = data;
    w->repeat_rate = rate;
    w->repeat_delay = delay;
}
static const struct wl_keyboard_listener keyboard_listener = {
    keyboard_keymap, keyboard_enter, keyboard_leave, keyboard_key, keyboard_modifiers, keyboard_repeat_info,
};

/* ---------- clipboard ---------- */

static const char *TEXT_MIME = "text/plain;charset=utf-8";

static void offer_offer(void *d, struct wl_data_offer *o, const char *mime) { (void)d; (void)o; (void)mime; }
static void offer_source_actions(void *d, struct wl_data_offer *o, uint32_t a) { (void)d; (void)o; (void)a; }
static void offer_action(void *d, struct wl_data_offer *o, uint32_t a) { (void)d; (void)o; (void)a; }
static const struct wl_data_offer_listener offer_listener = { offer_offer, offer_source_actions, offer_action };

static void device_data_offer(void *data, struct wl_data_device *dev, struct wl_data_offer *offer) {
    (void)dev;
    wl_data_offer_add_listener(offer, &offer_listener, data);
}
static void device_enter(void *d, struct wl_data_device *dev, uint32_t s, struct wl_surface *surf,
                         wl_fixed_t x, wl_fixed_t y, struct wl_data_offer *o) {
    (void)d; (void)dev; (void)s; (void)surf; (void)x; (void)y; (void)o;
}
static void device_leave(void *d, struct wl_data_device *dev) { (void)d; (void)dev; }
static void device_motion(void *d, struct wl_data_device *dev, uint32_t t, wl_fixed_t x, wl_fixed_t y) {
    (void)d; (void)dev; (void)t; (void)x; (void)y;
}
static void device_drop(void *d, struct wl_data_device *dev) { (void)d; (void)dev; }
static void device_selection(void *data, struct wl_data_device *dev, struct wl_data_offer *offer) {
    (void)dev;
    cwl_window *w = data;
    if (w->selection_offer && w->selection_offer != offer) wl_data_offer_destroy(w->selection_offer);
    w->selection_offer = offer;
}
static const struct wl_data_device_listener device_listener = {
    device_data_offer, device_enter, device_leave, device_motion, device_drop, device_selection,
};

static void source_target(void *d, struct wl_data_source *s, const char *m) { (void)d; (void)s; (void)m; }
static void source_send(void *data, struct wl_data_source *s, const char *mime, int32_t fd) {
    (void)s; (void)mime;
    cwl_window *w = data;
    if (w->own_clipboard) {
        const char *p = w->own_clipboard;
        size_t left = strlen(p);
        while (left > 0) {
            ssize_t n = write(fd, p, left);
            if (n <= 0) { if (errno == EINTR) continue; break; }
            p += n;
            left -= (size_t)n;
        }
    }
    close(fd);
}
static void source_cancelled(void *data, struct wl_data_source *s) {
    cwl_window *w = data;
    if (w->own_source == s) w->own_source = NULL;
    wl_data_source_destroy(s);
}
static void source_dnd_drop(void *d, struct wl_data_source *s) { (void)d; (void)s; }
static void source_dnd_finished(void *d, struct wl_data_source *s) { (void)d; (void)s; }
static void source_action(void *d, struct wl_data_source *s, uint32_t a) { (void)d; (void)s; (void)a; }
static const struct wl_data_source_listener source_listener = {
    source_target, source_send, source_cancelled, source_dnd_drop, source_dnd_finished, source_action,
};

void cwl_clipboard_set(cwl_window *w, const char *utf8) {
    if (!w->data_device || !w->data_manager) return;
    free(w->own_clipboard);
    w->own_clipboard = strdup(utf8 ? utf8 : "");
    struct wl_data_source *src = wl_data_device_manager_create_data_source(w->data_manager);
    wl_data_source_add_listener(src, &source_listener, w);
    wl_data_source_offer(src, TEXT_MIME);
    wl_data_source_offer(src, "text/plain");
    wl_data_source_offer(src, "UTF8_STRING");
    uint32_t serial = w->last_serial ? w->last_serial : w->keyboard_serial;
    wl_data_device_set_selection(w->data_device, src, serial);
    w->own_source = src;
    wl_display_flush(w->display);
}

char *cwl_clipboard_get(cwl_window *w) {
    if (w->own_source && w->own_clipboard) return strdup(w->own_clipboard);
    if (!w->selection_offer) return NULL;
    int fds[2];
    if (pipe2(fds, O_CLOEXEC) != 0) return NULL;
    wl_data_offer_receive(w->selection_offer, TEXT_MIME, fds[1]);
    close(fds[1]);
    wl_display_roundtrip(w->display);
    size_t cap = 4096, len = 0;
    char *buf = malloc(cap);
    struct pollfd pfd = { fds[0], POLLIN, 0 };
    for (;;) {
        if (poll(&pfd, 1, 1000) <= 0) break;
        if (len + 1024 > cap) { cap *= 2; buf = realloc(buf, cap); }
        ssize_t n = read(fds[0], buf + len, cap - len - 1);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) break;
        len += (size_t)n;
    }
    close(fds[0]);
    buf[len] = 0;
    return buf;
}

void cwl_free(void *p) { free(p); }

/* ---------- seat & registry ---------- */

static void seat_capabilities(void *data, struct wl_seat *seat, uint32_t caps) {
    cwl_window *w = data;
    if ((caps & WL_SEAT_CAPABILITY_POINTER) && !w->pointer) {
        w->pointer = wl_seat_get_pointer(seat);
        wl_pointer_add_listener(w->pointer, &pointer_listener, w);
        if (w->cursor_manager)
            w->cursor_device = wp_cursor_shape_manager_v1_get_pointer(w->cursor_manager, w->pointer);
    }
    if ((caps & WL_SEAT_CAPABILITY_KEYBOARD) && !w->keyboard) {
        w->keyboard = wl_seat_get_keyboard(seat);
        wl_keyboard_add_listener(w->keyboard, &keyboard_listener, w);
    }
}
static void seat_name(void *d, struct wl_seat *s, const char *n) { (void)d; (void)s; (void)n; }
static const struct wl_seat_listener seat_listener = { seat_capabilities, seat_name };

static uint32_t min_u(uint32_t a, uint32_t b) { return a < b ? a : b; }

static void registry_global(void *data, struct wl_registry *r, uint32_t name, const char *iface, uint32_t version) {
    cwl_window *w = data;
    if (strcmp(iface, wl_compositor_interface.name) == 0) {
        w->compositor = wl_registry_bind(r, name, &wl_compositor_interface, min_u(version, 6));
    } else if (strcmp(iface, xdg_wm_base_interface.name) == 0) {
        w->wm_base = wl_registry_bind(r, name, &xdg_wm_base_interface, min_u(version, 5));
        xdg_wm_base_add_listener(w->wm_base, &wm_base_listener, w);
    } else if (strcmp(iface, wl_seat_interface.name) == 0 && !w->seat) {
        w->seat = wl_registry_bind(r, name, &wl_seat_interface, min_u(version, 9));
    } else if (strcmp(iface, zxdg_decoration_manager_v1_interface.name) == 0) {
        w->decoration_manager = wl_registry_bind(r, name, &zxdg_decoration_manager_v1_interface, 1);
    } else if (strcmp(iface, wp_fractional_scale_manager_v1_interface.name) == 0) {
        w->fractional_manager = wl_registry_bind(r, name, &wp_fractional_scale_manager_v1_interface, 1);
    } else if (strcmp(iface, wp_viewporter_interface.name) == 0) {
        w->viewporter = wl_registry_bind(r, name, &wp_viewporter_interface, 1);
    } else if (strcmp(iface, wp_cursor_shape_manager_v1_interface.name) == 0) {
        w->cursor_manager = wl_registry_bind(r, name, &wp_cursor_shape_manager_v1_interface, 1);
    } else if (strcmp(iface, wl_data_device_manager_interface.name) == 0) {
        w->data_manager = wl_registry_bind(r, name, &wl_data_device_manager_interface, min_u(version, 3));
    }
}
static void registry_remove(void *d, struct wl_registry *r, uint32_t n) { (void)d; (void)r; (void)n; }
static const struct wl_registry_listener registry_listener = { registry_global, registry_remove };

/* ---------- EGL ---------- */

static int init_egl(cwl_window *w) {
    PFNEGLGETPLATFORMDISPLAYEXTPROC get_platform_display =
        (PFNEGLGETPLATFORMDISPLAYEXTPROC)eglGetProcAddress("eglGetPlatformDisplayEXT");
    w->egl_display = get_platform_display
        ? get_platform_display(EGL_PLATFORM_WAYLAND_KHR, w->display, NULL)
        : eglGetDisplay((EGLNativeDisplayType)w->display);
    if (w->egl_display == EGL_NO_DISPLAY) { set_error("eglGetDisplay failed%s", NULL); return 0; }
    if (!eglInitialize(w->egl_display, NULL, NULL)) { set_error("eglInitialize failed%s", NULL); return 0; }
    if (!eglBindAPI(EGL_OPENGL_API)) { set_error("eglBindAPI(OpenGL) failed%s", NULL); return 0; }

    const EGLint config_attrs[] = {
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_RENDERABLE_TYPE, EGL_OPENGL_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
        EGL_STENCIL_SIZE, 8,
        EGL_NONE,
    };
    EGLint count = 0;
    if (!eglChooseConfig(w->egl_display, config_attrs, &w->egl_config, 1, &count) || count == 0) {
        set_error("no suitable EGL config%s", NULL);
        return 0;
    }
    const EGLint context_attrs[] = {
        EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 3,
        EGL_CONTEXT_OPENGL_PROFILE_MASK, EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT,
        EGL_NONE,
    };
    w->egl_context = eglCreateContext(w->egl_display, w->egl_config, EGL_NO_CONTEXT, context_attrs);
    if (w->egl_context == EGL_NO_CONTEXT) {
        w->egl_context = eglCreateContext(w->egl_display, w->egl_config, EGL_NO_CONTEXT, NULL);
    }
    if (w->egl_context == EGL_NO_CONTEXT) { set_error("eglCreateContext failed%s", NULL); return 0; }

    w->egl_w = cwl_buffer_width(w);
    w->egl_h = cwl_buffer_height(w);
    w->egl_window = wl_egl_window_create(w->surface, w->egl_w, w->egl_h);
    w->egl_surface = eglCreateWindowSurface(w->egl_display, w->egl_config,
                                            (EGLNativeWindowType)w->egl_window, NULL);
    if (w->egl_surface == EGL_NO_SURFACE) { set_error("eglCreateWindowSurface failed%s", NULL); return 0; }
    if (!eglMakeCurrent(w->egl_display, w->egl_surface, w->egl_surface, w->egl_context)) {
        set_error("eglMakeCurrent failed%s", NULL);
        return 0;
    }
    /* Pacing comes from frame callbacks; never block in swap. */
    eglSwapInterval(w->egl_display, 0);
    return 1;
}

void *cwl_gl_proc(const char *name) { return (void *)eglGetProcAddress(name); }

int cwl_gl_framebuffer(void) {
    GLint fb = 0;
    glGetIntegerv(0x8CA6 /* GL_FRAMEBUFFER_BINDING */, &fb);
    return fb;
}

int cwl_make_current(cwl_window *w) {
    int bw = cwl_buffer_width(w), bh = cwl_buffer_height(w);
    if (bw != w->egl_w || bh != w->egl_h) {
        wl_egl_window_resize(w->egl_window, bw, bh, 0, 0);
        w->egl_w = bw;
        w->egl_h = bh;
        apply_buffer_geometry(w);
    }
    return eglMakeCurrent(w->egl_display, w->egl_surface, w->egl_surface, w->egl_context) ? 1 : 0;
}

int cwl_swap(cwl_window *w) {
    if (!w->frame_callback) {
        w->frame_callback = wl_surface_frame(w->surface);
        wl_callback_add_listener(w->frame_callback, &frame_listener, w);
    }
    return eglSwapBuffers(w->egl_display, w->egl_surface) ? 1 : 0;
}

/* ---------- lifecycle ---------- */

cwl_window *cwl_open(const char *title, const char *app_id, int width, int height) {
    cwl_window *w = calloc(1, sizeof *w);
    w->width = width > 0 ? width : 800;
    w->height = height > 0 ? height : 600;
    w->integer_scale = 1;
    w->cursor_shape = CWL_CURSOR_DEFAULT;
    w->repeat_rate = 25;
    w->repeat_delay = 600;
    w->wake_fd = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);

    w->display = wl_display_connect(NULL);
    if (!w->display) { set_error("cannot connect to the Wayland display (WAYLAND_DISPLAY unset?)%s", NULL); free(w); return NULL; }
    w->xkb = xkb_context_new(XKB_CONTEXT_NO_FLAGS);
    w->registry = wl_display_get_registry(w->display);
    wl_registry_add_listener(w->registry, &registry_listener, w);
    wl_display_roundtrip(w->display);
    if (!w->compositor || !w->wm_base) { set_error("compositor lacks wl_compositor/xdg_wm_base%s", NULL); cwl_close(w); return NULL; }
    if (w->seat) wl_seat_add_listener(w->seat, &seat_listener, w);
    if (w->seat && w->data_manager) {
        w->data_device = wl_data_device_manager_get_data_device(w->data_manager, w->seat);
        wl_data_device_add_listener(w->data_device, &device_listener, w);
    }

    w->surface = wl_compositor_create_surface(w->compositor);
    wl_surface_add_listener(w->surface, &surface_listener, w);
    if (w->fractional_manager && w->viewporter) {
        w->fractional = wp_fractional_scale_manager_v1_get_fractional_scale(w->fractional_manager, w->surface);
        wp_fractional_scale_v1_add_listener(w->fractional, &fractional_listener, w);
        w->viewport = wp_viewporter_get_viewport(w->viewporter, w->surface);
    }
    w->xdg_surface = xdg_wm_base_get_xdg_surface(w->wm_base, w->surface);
    xdg_surface_add_listener(w->xdg_surface, &xdg_surface_listener, w);
    w->toplevel = xdg_surface_get_toplevel(w->xdg_surface);
    xdg_toplevel_add_listener(w->toplevel, &toplevel_listener, w);
    xdg_toplevel_set_title(w->toplevel, title ? title : "");
    if (app_id) xdg_toplevel_set_app_id(w->toplevel, app_id);
    if (w->decoration_manager) {
        w->decoration = zxdg_decoration_manager_v1_get_toplevel_decoration(w->decoration_manager, w->toplevel);
        zxdg_toplevel_decoration_v1_set_mode(w->decoration, ZXDG_TOPLEVEL_DECORATION_V1_MODE_SERVER_SIDE);
    }
    wl_surface_commit(w->surface);
    /* Wait for the first configure (and the initial scale) before creating the EGL surface. */
    while (!w->configured) {
        if (wl_display_dispatch(w->display) < 0) { set_error("Wayland connection lost%s", NULL); cwl_close(w); return NULL; }
    }
    wl_display_roundtrip(w->display);
    if (!init_egl(w)) { cwl_close(w); return NULL; }
    apply_buffer_geometry(w);
    return w;
}

void cwl_close(cwl_window *w) {
    if (!w) return;
    if (w->egl_display != EGL_NO_DISPLAY && w->egl_display) {
        eglMakeCurrent(w->egl_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (w->egl_surface) eglDestroySurface(w->egl_display, w->egl_surface);
        if (w->egl_context) eglDestroyContext(w->egl_display, w->egl_context);
        eglTerminate(w->egl_display);
    }
    if (w->egl_window) wl_egl_window_destroy(w->egl_window);
    if (w->frame_callback) wl_callback_destroy(w->frame_callback);
    if (w->own_source) wl_data_source_destroy(w->own_source);
    if (w->selection_offer) wl_data_offer_destroy(w->selection_offer);
    if (w->data_device) wl_data_device_destroy(w->data_device);
    if (w->cursor_device) wp_cursor_shape_device_v1_destroy(w->cursor_device);
    if (w->viewport) wp_viewport_destroy(w->viewport);
    if (w->fractional) wp_fractional_scale_v1_destroy(w->fractional);
    if (w->decoration) zxdg_toplevel_decoration_v1_destroy(w->decoration);
    if (w->toplevel) xdg_toplevel_destroy(w->toplevel);
    if (w->xdg_surface) xdg_surface_destroy(w->xdg_surface);
    if (w->surface) wl_surface_destroy(w->surface);
    if (w->keyboard) wl_keyboard_destroy(w->keyboard);
    if (w->pointer) wl_pointer_destroy(w->pointer);
    if (w->xkb_state) xkb_state_unref(w->xkb_state);
    if (w->keymap) xkb_keymap_unref(w->keymap);
    if (w->xkb) xkb_context_unref(w->xkb);
    if (w->display) wl_display_disconnect(w->display);
    if (w->wake_fd >= 0) close(w->wake_fd);
    free(w->own_clipboard);
    free(w);
}

/* ---------- loop ---------- */

void cwl_wake(cwl_window *w) {
    uint64_t one = 1;
    ssize_t r = write(w->wake_fd, &one, sizeof one);
    (void)r;
}

int cwl_fd(cwl_window *w) { return wl_display_get_fd(w->display); }

int cwl_prepare(cwl_window *w) {
    struct wl_display *d = w->display;
    while (wl_display_prepare_read(d) != 0) {
        if (wl_display_dispatch_pending(d) < 0) return -1;
    }
    if (wl_display_flush(d) < 0 && errno != EAGAIN) {
        wl_display_cancel_read(d);
        return -1;
    }
    return 0;
}

int cwl_timeout(cwl_window *w) {
    if (w->q_len > 0) return 0;
    if (w->repeat_key && w->repeat_rate > 0) {
        uint64_t now = now_ms();
        return w->repeat_next_ms > now ? (int)(w->repeat_next_ms - now) : 0;
    }
    return -1;
}

int cwl_process(cwl_window *w, int revents) {
    struct wl_display *d = w->display;
    if (revents & POLLIN) {
        if (wl_display_read_events(d) < 0) return -1;
    } else {
        wl_display_cancel_read(d);
    }
    if (revents & (POLLERR | POLLHUP)) return -1;
    if (wl_display_dispatch_pending(d) < 0) return -1;
    if (w->repeat_key && w->repeat_rate > 0) {
        uint64_t now = now_ms();
        while (w->repeat_key && now >= w->repeat_next_ms) {
            emit_key(w, w->repeat_key, 1, 1, (uint32_t)now);
            w->repeat_next_ms += (uint64_t)(1000 / w->repeat_rate);
        }
    }
    return 0;
}

int cwl_dispatch(cwl_window *w, int timeout_ms) {
    if (cwl_prepare(w) < 0) return -1;
    int t = cwl_timeout(w);
    if (t >= 0 && (timeout_ms < 0 || t < timeout_ms)) timeout_ms = t;
    struct pollfd fds[2] = {
        { wl_display_get_fd(w->display), POLLIN, 0 },
        { w->wake_fd, POLLIN, 0 },
    };
    if (poll(fds, 2, timeout_ms) < 0 && errno != EINTR) { wl_display_cancel_read(w->display); return -1; }
    if (fds[1].revents & POLLIN) cwl_wakefd_drain(w->wake_fd);
    return cwl_process(w, fds[0].revents);
}

int cwl_wakefd_create(void) { return eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC); }
void cwl_wakefd_signal(int fd) {
    uint64_t one = 1;
    ssize_t r = write(fd, &one, sizeof one);
    (void)r;
}
void cwl_wakefd_drain(int fd) {
    uint64_t v;
    ssize_t r = read(fd, &v, sizeof v);
    (void)r;
}

/* ---------- window state ---------- */

void cwl_set_title(cwl_window *w, const char *title) { xdg_toplevel_set_title(w->toplevel, title ? title : ""); }
void cwl_set_fullscreen(cwl_window *w, int fullscreen) {
    if (fullscreen) xdg_toplevel_set_fullscreen(w->toplevel, NULL);
    else xdg_toplevel_unset_fullscreen(w->toplevel);
}
void cwl_set_maximized(cwl_window *w, int maximized) {
    if (maximized) xdg_toplevel_set_maximized(w->toplevel);
    else xdg_toplevel_unset_maximized(w->toplevel);
}
void cwl_set_minimized(cwl_window *w) { xdg_toplevel_set_minimized(w->toplevel); }
void cwl_set_min_size(cwl_window *w, int width, int height) { xdg_toplevel_set_min_size(w->toplevel, width, height); }
void cwl_set_cursor(cwl_window *w, int shape) {
    if (shape == w->cursor_shape) return;
    w->cursor_shape = shape;
    apply_cursor(w);
}
