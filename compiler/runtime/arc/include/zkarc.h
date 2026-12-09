/* ZKotlin ARC runtime: stable C ABI (zkotlinc --memory=arc).
 *
 * Rules (compiler/docs/arc.md has the full contract):
 *   - A ZKotlin object lives on the thread that runs the Kotlin program (the "owner thread"). Its strong count
 *     is not atomic: only the owner thread may touch the object or call a function marked [owner].
 *   - Anything that crosses to another thread, or that C keeps after the call that received it, is a handle:
 *     zk_arc_handle (strong) or zk_arc_weak (weak). Their counts are atomic; functions marked [any] may be
 *     called from any thread.
 *   - An object is destroyed on the owner thread as soon as its strong count is zero and no strong handle is
 *     left. The one deferred case: the last strong handle is released on another thread after the owner
 *     thread already dropped its own references. The object is then destroyed by the owner thread's next
 *     zk_arc_drain(); the runtime also drains when the owner thread creates a handle or a weak handle, and
 *     at exit.
 *   - Reference cycles are never collected. Break them with a weak reference.
 *
 * ZKARC_ABI_VERSION changes on any incompatible change to a signature, a struct or the rules above. */
#ifndef ZKARC_H
#define ZKARC_H
#include <stdint.h>

#define ZKARC_ABI_VERSION 1

#ifdef __cplusplus
extern "C" {
#endif

/* Strong handle: keeps the object alive. Opaque. */
typedef struct zk_arc_handle zk_arc_handle;
/* Weak handle: does not keep the object alive; upgrade fails once it is destroyed. Opaque. */
typedef struct zk_arc_weak zk_arc_weak;

/* [any] ZKARC_ABI_VERSION the linked runtime was built with. */
uint32_t zk_arc_abi_version(void);
/* Makes the calling thread the owner. The generated `main` calls it before any Kotlin code; a host that runs
 * generated code without that `main` calls it once on the thread that will run it. Later calls are ignored.
 * Without it the first thread to call an [owner] function becomes the owner. */
void zk_arc_init(void);
/* [any] 1 on the owner thread, else 0. */
int32_t zk_arc_is_owner_thread(void);

/* ---- objects, owner thread only -------------------------------------------------------------------- */
/* [owner] +1 on a ZKotlin object (NULL is ignored). */
void zk_arc_retain(void *obj);
/* [owner] -1; destroys the object at zero (NULL is ignored). */
void zk_arc_release(void *obj);

/* ---- strong handles ---------------------------------------------------------------------------------- */
/* [owner] New strong handle for obj, with one reference owned by the caller. obj must not be NULL. */
zk_arc_handle *zk_arc_handle_new(void *obj);
/* [owner] The object, borrowed: valid while the caller holds the handle. Never NULL. */
void *zk_arc_handle_get(zk_arc_handle *h);
/* [any] +1 on the handle; returns h. */
zk_arc_handle *zk_arc_handle_retain(zk_arc_handle *h);
/* [any] -1 on the handle. */
void zk_arc_handle_release(zk_arc_handle *h);

/* ---- weak handles ------------------------------------------------------------------------------------ */
/* [owner] New weak handle for obj, with one reference owned by the caller. obj must not be NULL. */
zk_arc_weak *zk_arc_weak_new(void *obj);
/* [any] New weak handle for the object of h, with one reference owned by the caller. */
zk_arc_weak *zk_arc_weak_from_handle(zk_arc_handle *h);
/* [owner] The object with +1 for the caller, or NULL once it is destroyed. */
void *zk_arc_weak_get(zk_arc_weak *w);
/* [any] A strong handle with one reference owned by the caller, or NULL once the object is destroyed. */
zk_arc_handle *zk_arc_weak_upgrade(zk_arc_weak *w);
/* [any] +1 on the weak handle; returns w. */
zk_arc_weak *zk_arc_weak_retain(zk_arc_weak *w);
/* [any] -1 on the weak handle. */
void zk_arc_weak_release(zk_arc_weak *w);

/* ---- owner thread housekeeping ----------------------------------------------------------------------- */
/* [owner] Destroys the objects whose last strong handle was released on another thread. */
void zk_arc_drain(void);

typedef struct {
    uint64_t control_blocks_live;  /* objects that currently have a handle or weak reference record */
    uint64_t control_blocks_total; /* records ever created */
    uint64_t weak_cleared;         /* objects destroyed while weakly referenced */
    uint64_t kept_by_handle;       /* times an object reached zero on the owner thread but a handle kept it */
    uint64_t deferred_destroys;    /* destructions handed to the owner thread by another thread */
} zk_arc_stats_t;
/* [any] Counters since program start. */
void zk_arc_stats(zk_arc_stats_t *out);

/* ---- generated code only ----------------------------------------------------------------------------- */
/* [owner] Called when the strong count of an object with a record reaches zero: 1 = destroy it now, 0 = a
 * strong handle keeps it alive. */
int32_t zk_arc_on_zero(void *obj);
/* [owner] --leak-check builds: the program's classes, so that the exit report can name what is still alive. */
typedef struct { const void *vtable; const char *name; } zk_arc_class_name;
void zk_arc_leak_classes(const zk_arc_class_name *table, uintptr_t n);

#ifdef __cplusplus
}
#endif
#endif
