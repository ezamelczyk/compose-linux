/*
 * Replaces Skia's GLX-only GrGLMakeNativeInterface() (bundled in Skiko's Linux klib) with one
 * that resolves GL entry points through EGL, so DirectContext.makeGL() works on Wayland.
 * cwl.def links with --wrap=_Z23GrGLMakeNativeInterfacev, which sends every call to this
 * __wrap_ function regardless of archive order.
 *
 * sk_sp<const GrGLInterface> is non-trivially copyable, so the Itanium C++ ABI returns it
 * through a hidden pointer passed as the first argument (and echoed back in rax).
 */
#include <EGL/egl.h>
#include <stddef.h>

typedef void (*GrGLFuncPtr)(void);
typedef GrGLFuncPtr (*GrGLGetProc)(void *ctx, const char *name);

/* sk_sp<const GrGLInterface> GrGLMakeAssembledInterface(void*, GrGLGetProc) */
extern void **_Z26GrGLMakeAssembledInterfacePvPFPFvvES_PKcE(void **ret, void *ctx, GrGLGetProc get);

static GrGLFuncPtr egl_get_proc(void *ctx, const char *name) {
    (void)ctx;
    return (GrGLFuncPtr)eglGetProcAddress(name);
}

/* sk_sp<const GrGLInterface> GrGLMakeNativeInterface() */
void **__wrap__Z23GrGLMakeNativeInterfacev(void **ret) {
    return _Z26GrGLMakeAssembledInterfacePvPFPFvvES_PKcE(ret, NULL, egl_get_proc);
}
