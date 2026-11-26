/*
 * cwl — minimal Wayland + EGL window layer for Compose on Linux native.
 *
 * All coordinates in events are in *logical* (surface-local) units; multiply by
 * cwl_scale() to get buffer pixels. Single-threaded: call everything from the
 * thread that called cwl_open().
 */
#ifndef CWL_H
#define CWL_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct cwl_window cwl_window;

enum cwl_event_type {
    CWL_EV_NONE = 0,
    CWL_EV_CONFIGURE,      /* width/height (logical), scale, flags = CWL_STATE_* */
    CWL_EV_CLOSE,
    CWL_EV_FRAME,          /* compositor wants the next frame */
    CWL_EV_POINTER_ENTER,  /* x, y */
    CWL_EV_POINTER_LEAVE,
    CWL_EV_POINTER_MOTION, /* x, y */
    CWL_EV_POINTER_BUTTON, /* x, y, button (linux BTN_*), pressed */
    CWL_EV_POINTER_AXIS,   /* x, y, dx, dy (in "lines"; positive = down/right), flags: 1 = discrete wheel */
    CWL_EV_KEY,            /* keycode (evdev), keysym, pressed, repeat, mods, text */
    CWL_EV_FOCUS,          /* pressed = 1 when keyboard focus gained, 0 when lost */
};

enum cwl_state {
    CWL_STATE_MAXIMIZED = 1,
    CWL_STATE_FULLSCREEN = 2,
    CWL_STATE_ACTIVATED = 4,
    CWL_STATE_RESIZING = 8,
};

enum cwl_mod {
    CWL_MOD_SHIFT = 1,
    CWL_MOD_CTRL = 2,
    CWL_MOD_ALT = 4,
    CWL_MOD_META = 8,
    CWL_MOD_CAPS = 16,
    CWL_MOD_NUM = 32,
};

/* Matches wp_cursor_shape_device_v1.shape values. */
enum cwl_cursor {
    CWL_CURSOR_DEFAULT = 1,
    CWL_CURSOR_POINTER = 4,
    CWL_CURSOR_TEXT = 9,
    CWL_CURSOR_CROSSHAIR = 8,
    CWL_CURSOR_HIDDEN = 0,
};

typedef struct cwl_event {
    int32_t type;
    int32_t width, height;
    double scale;
    uint32_t flags;
    double x, y;
    double dx, dy;
    uint32_t button;
    int32_t pressed;
    int32_t repeat;
    uint32_t keycode;
    uint32_t keysym;
    uint32_t mods;
    uint32_t time_ms;
    char text[32];
} cwl_event;

/* Returns NULL on failure; cwl_last_error() tells why. */
cwl_window *cwl_open(const char *title, const char *app_id, int width, int height);
const char *cwl_last_error(void);
void cwl_close(cwl_window *w);

/* Flush requests, wait up to timeout_ms (-1 = forever) for compositor events or
 * cwl_wake(), dispatch them, and fire key repeat. Returns -1 when the connection died. */
int cwl_dispatch(cwl_window *w, int timeout_ms);
/* Thread-safe: interrupts a blocking cwl_dispatch(). */
void cwl_wake(cwl_window *w);
/* Event-loop integration for several windows: cwl_prepare() before poll()ing cwl_fd() for
 * POLLIN, then cwl_process() with the returned revents. cwl_timeout() is the longest the poll may
 * wait (-1 = no limit) so key repeat and already-queued events are not delayed. */
int cwl_fd(cwl_window *w);
int cwl_prepare(cwl_window *w);
int cwl_timeout(cwl_window *w);
int cwl_process(cwl_window *w, int revents);
/* An eventfd for waking a poll() from other threads. */
int cwl_wakefd_create(void);
void cwl_wakefd_signal(int fd);
void cwl_wakefd_drain(int fd);
/* Pops the next queued event; returns 0 when the queue is empty. */
int cwl_next_event(cwl_window *w, cwl_event *out);

int cwl_width(cwl_window *w);       /* logical */
int cwl_height(cwl_window *w);      /* logical */
double cwl_scale(cwl_window *w);
int cwl_buffer_width(cwl_window *w);
int cwl_buffer_height(cwl_window *w);

/* Makes the EGL context current; resizes the EGL surface to the buffer size. */
int cwl_make_current(cwl_window *w);
/* Asks for a CWL_EV_FRAME after the next swap, then swaps. */
int cwl_swap(cwl_window *w);
/* GL function lookup for Skia. */
void *cwl_gl_proc(const char *name);
/* Currently bound framebuffer (normally 0). */
int cwl_gl_framebuffer(void);

void cwl_set_title(cwl_window *w, const char *title);
void cwl_set_fullscreen(cwl_window *w, int fullscreen);
void cwl_set_maximized(cwl_window *w, int maximized);
void cwl_set_cursor(cwl_window *w, int shape);
void cwl_set_minimized(cwl_window *w);
void cwl_set_min_size(cwl_window *w, int width, int height);

/* Clipboard (text/plain;charset=utf-8). cwl_clipboard_get returns a malloc'd string or NULL. */
void cwl_clipboard_set(cwl_window *w, const char *utf8);
char *cwl_clipboard_get(cwl_window *w);
void cwl_free(void *p);

#ifdef __cplusplus
}
#endif
#endif
