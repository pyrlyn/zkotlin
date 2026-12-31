// Minimal runtime for ZKotlin compiler (zkotlinc). Linked into every program by clang.
#include <inttypes.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#ifndef __wasi__
#include <sys/resource.h>
#endif
#include <time.h>
#include <unistd.h>

#include "zgc.h" /* memory manager interface; implementation in compiler/gc/<name>/gc.c (zkotlinc --gc) */
#if !defined(ZGC_API_VERSION) || ZGC_API_VERSION != 1
#error "compiler/gc (pyrlyn/zgc) has an incompatible zgc.h; update native/gc/build.zig.zon and run native/gc/ensure_pkg.sh"
#endif
#include "common/object.inc"
#ifndef RT_JS
/* Numbers are formatted without printf (kxfmt.h): printf_core and, on wasm32, long double soft-float were 17 KB of
 * every wasm module. Only --leak-check's report still uses fprintf. */
#include "kxfmt.h"
static void err_s(const char *s) { fputs(s ? s : "(null)", stderr); }
static void err_i64(int64_t v) { char b[24]; kx_i64_dec(b, v); fputs(b, stderr); }
/* An uncaught exception: stdout flushed, then "Exception in thread "main" " and the message on stderr. */
static void err_begin(void) { fflush(stdout); fputs("Exception in thread \"main\" ", stderr); }
#endif

// ---- leak check (zkotlinc --leak-check => -DRT_LEAKCHECK) ----------------
// Counts live runtime objects per kind; at exit prints a report to stderr and exits with 3
// if any object (class instance, StringBuilder, ArrayList, HashMap, array, string) is still live.
#ifdef RT_LEAKCHECK
enum { LK_OBJ, LK_SB, LK_LIST, LK_MAP, LK_ARR, LK_STR, LK_N };
static int64_t rt_live[LK_N], rt_total[LK_N], rt_peak[LK_N];
#define LK(k, d) do { rt_live[k] += (d); if ((d) > 0) { rt_total[k] += (d); if (rt_live[k] > rt_peak[k]) rt_peak[k] = rt_live[k]; } } while (0)
static const char *lk_names[LK_N] = {"object", "StringBuilder", "ArrayList", "HashMap", "array", "string"};
__attribute__((destructor)) static void rt_leak_report(void) {
    fflush(stdout);
    int64_t bad = 0;
    for (int k = 0; k < LK_N; k++) {
        fprintf(stderr, "leak-check: %s allocated=%lld peak=%lld live=%lld\n", lk_names[k], (long long)rt_total[k], (long long)rt_peak[k], (long long)rt_live[k]);
        bad += rt_live[k];
    }
    fprintf(stderr, "leak-check: %s\n", bad ? "FAIL" : "OK");
    if (bad) _exit(3);
}
void rt_leak_obj(int64_t d) { LK(LK_OBJ, d); }
/* --memory=arc: its runtime names the classes of the live objects ahead of the report above. */
void rt_leak_line(const char *what, const char *name, int64_t live) { fprintf(stderr, "leak-check: %s%s live=%lld\n", what, name, (long long)live); }
#else
#define LK(k, d) ((void)0)
#endif

#ifdef RT_JS
/* --target=js (-DRT_JS): rt_nanos, number printing and the exception messages (rt_throw, rt_panic, rt_bad_step,
 * rt_oob) are defined in compiler/runtime/js/runtime.js with JS number formatting, so programs carry no printf.
 * runtime.c calls these runtime.js functions: */
int js_i64_str(char *buf, int64_t v, int is_unsigned); /* decimal digits and a NUL into buf (<= 21 bytes); returns the count */
int js_f64_str(char *buf, double d); /* fmt_fp's text of d and a NUL into buf (<= 25 bytes); returns the count */
int js_f32_str(char *buf, float d);  /* the same for a float */
__attribute__((noreturn)) void js_list_oob(int64_t i, int64_t len);
__attribute__((noreturn)) void js_sb_len_oob(int64_t n);
__attribute__((noreturn)) void js_map_no_key(int skeys, int64_t k);
#elif defined(__wasi__) || defined(__linux__) /* --target=wasm (wasm32-wasi) and Linux: no CLOCK_UPTIME_RAW */
int64_t rt_nanos(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return (int64_t)t.tv_sec * 1000000000 + t.tv_nsec; }
#else
int64_t rt_nanos(void) { return (int64_t)clock_gettime_nsec_np(CLOCK_UPTIME_RAW); }
#endif

// ---- bounded release ---------------------------------------------------------
// Below rt_rel_limit on the C stack @relz.C leaves its object here instead of nesting another frame. The
// first call empties the stack itself, with the limit moved just below its own frame, so the release goes
// no deeper than rel_drain_room past that call, and every object is released before it returns. Recursion
// would have released the deferred objects before their parents are freed; the difference is visible only
// to the collector, which does not start meanwhile (zgc.h).
// Only the mutator thread releases objects (the epoch collector returns dead ones to it), so one limit is enough.
#define REL_STACK (4 * 1024 * 1024)
char *rt_rel_limit;
int rt_rel_draining;
_Thread_local int rt_trav_mode;
#ifdef RT_JS
/* js: the frame address is runtime.js's count of 4 KB per active frame that takes it (the @relz.C chain), so
 * 4 MB (as on wasi) allows 1024 nested releases, which node's default stack (about 1 MB) holds; the drain allows
 * 128 more. No getrlimit. */
#define REL_JS (4 * 1024 * 1024)
static const size_t rel_drain_room = REL_JS / 8;
#else
static size_t rel_drain_room;
#endif
static PtrStack rel_pending;

__attribute__((constructor)) static void rel_limit_init(void) {
#ifdef RT_JS
    rt_rel_limit = (char *)__builtin_frame_address(0) - REL_JS;
#else
    size_t room = REL_STACK;
#ifndef __wasi__ /* wasm: the linker sets the shadow stack size (zkotlinc links -z stack-size) */
    struct rlimit r;
    if (getrlimit(RLIMIT_STACK, &r) == 0 && r.rlim_cur / 2 < room) room = r.rlim_cur / 2;
#endif
    rt_rel_limit = (char *)__builtin_frame_address(0) - room;
    rel_drain_room = room / 8; /* limit + drain must fit a small stack too */
#endif
}

void rt_rel_defer(void *obj) {
    stack_push(&rel_pending, obj);
    if (rt_rel_draining) return;
    rt_rel_draining = 1;
    char *limit = rt_rel_limit;
    rt_rel_limit = (char *)__builtin_frame_address(0) - rel_drain_room;
    while (rel_pending.len) {
        void *o = stack_pop(&rel_pending);
        /* rel takes a count of 1 to zero, the path into @relz.C. A dying acyclic object still reads 1 here,
         * since generated code publishes the zero only for cyclic ones, so this cannot be an increment. */
        *header(o) = (*header(o) & ~ZGC_CNT_MASK) | 1;
        vtab(o)->rel(o);
    }
    rt_rel_limit = limit;
    rt_rel_draining = 0;
}

#ifdef RT_LEAN_EXIT
/* --target=js: no ZGC_STATS report and no final collection at exit (nothing can observe either). */
void rt_gc_note_pause(int64_t pause_ns) { (void)pause_ns; }
#ifdef RT_JS
void rt_exit_flush(void) {} /* runtime.js flushes stdout after main and in exit() */
#else
void rt_exit_flush(void) { fflush(stdout); }
#endif
#else
/* Every collector pause, kept only to report percentiles at exit (ZGC_STATS=1). */
static int64_t *gc_pauses; static size_t gc_pauses_len, gc_pauses_cap;
void rt_gc_note_pause(int64_t pause_ns) {
    if (gc_pauses_len == gc_pauses_cap) {
        size_t cap = gc_pauses_cap ? gc_pauses_cap * 2 : 1024;
        int64_t *p = realloc(gc_pauses, cap * sizeof *p);
        if (!p) return; /* statistics only: drop the sample rather than fail */
        gc_pauses = p; gc_pauses_cap = cap;
    }
    gc_pauses[gc_pauses_len++] = pause_ns;
}
/* The report sorts the pauses with its own heapsort and formats its numbers itself: libc's qsort and printf would
 * be linked into every program for a line printed only with ZGC_STATS=1 (13 KB and 17 KB of a 44 KB wasm module). */
static void gc_sift(int64_t *a, size_t i, size_t n) {
    for (;;) {
        size_t c = 2 * i + 1;
        if (c >= n) return;
        if (c + 1 < n && a[c + 1] > a[c]) c++;
        if (a[i] >= a[c]) return;
        int64_t t = a[i]; a[i] = a[c]; a[c] = t; i = c;
    }
}
static void gc_sort(int64_t *a, size_t n) {
    for (size_t i = n / 2; i-- > 0;) gc_sift(a, i, n);
    for (size_t e = n; e-- > 1;) { int64_t t = a[0]; a[0] = a[e]; a[e] = t; gc_sift(a, 0, e); }
}
/* Nearest-rank percentile of the sorted pauses in ns; 0 with no pauses. */
static int64_t gc_pause_pct(double q) {
    if (!gc_pauses_len) return 0;
    size_t i = (size_t)(q * gc_pauses_len + 0.999999); if (i < 1) i = 1; if (i > gc_pauses_len) i = gc_pauses_len;
    return gc_pauses[i - 1];
}
static void gc_put_u64(uint64_t v, int width) { /* decimal, zero-padded to width digits */
    char b[24]; int i = 23; b[i] = 0;
    do { b[--i] = (char)('0' + v % 10); v /= 10; } while (v || 23 - i < width);
    fputs(b + i, stderr);
}
static void gc_put_i64(int64_t v) { if (v < 0) { fputc('-', stderr); gc_put_u64(0 - (uint64_t)v, 1); } else gc_put_u64((uint64_t)v, 1); }
/* ns as milliseconds with 3 decimals (printf's %.3f of ns / 1e6, rounded half to even on the microsecond). */
static void gc_put_ms(int64_t ns) {
    if (ns < 0) { fputc('-', stderr); ns = -ns; }
    uint64_t us = (uint64_t)ns / 1000, r = (uint64_t)ns % 1000;
    if (r > 500 || (r == 500 && (us & 1))) us++;
    gc_put_u64(us / 1000, 1); fputc('.', stderr); gc_put_u64(us % 1000, 3);
}

/* At exit: final collection; ZGC_STATS=1 prints the GC's statistics to stderr (bench/gc/micro.sh). */
void rt_exit_flush(void) {
    rt_gc_collect(); fflush(stdout);
    const char *e = getenv("ZGC_STATS");
    if (e && *e && *e != '0') {
        ZgcStats st; rt_gc_stats(&st);
        gc_sort(gc_pauses, gc_pauses_len);
        fputs("gc-stats: gc=", stderr); fputs(rt_gc_name(), stderr);
        fputs(" collections=", stderr); gc_put_i64(st.collections);
        fputs(" reclaimed=", stderr); gc_put_i64(st.reclaimed);
        fputs(" pause_total=", stderr); gc_put_ms(st.pause_ns_total);
        fputs(" pause_max=", stderr); gc_put_ms(st.pause_ns_max);
        fputs(" pause_p50=", stderr); gc_put_ms(gc_pause_pct(0.50));
        fputs(" pause_p99=", stderr); gc_put_ms(gc_pause_pct(0.99));
        fputc('\n', stderr);
    }
}
#endif

#ifdef RT_LEAKCHECK
int rt_leakcheck = 1;
#else
int rt_leakcheck = 0;
#endif
#ifndef RT_JS
void rt_throw(const char *cls, const char *msg) {
    err_begin(); err_s(cls);
    if (msg) { fputs(": ", stderr); err_s(msg); }
    fputc('\n', stderr);
    exit(1);
}
void rt_bad_step(int64_t step) {
    err_begin(); err_s("java.lang.IllegalArgumentException: Step must be positive, was: "); err_i64(step); err_s(".\n");
    exit(1);
}
void rt_panic(const char *msg) {
    err_begin(); err_s("java.lang.IllegalStateException: "); err_s(msg); fputc('\n', stderr);
    exit(1);
}
#endif

// ---- printing -------------------------------------------------------------

#ifndef RT_JS
/* Kotlin-style Double formatting (kxfmt.h): shortest round-trip digits; plain notation for 1e-3 <= |d| < 1e7,
   otherwise computerized scientific notation (e.g. 3.3358775E8, 1.0E-4), always with a '.'. buf: >= 26 bytes. */
static void fmt_fp(char *buf, size_t n, double d, int f32) { (void)n; kx_fmt_fp(buf, d, f32); }
#endif

void rt_print_str(const char *s) { fputs(s ? s : "null", stdout); }
#ifndef RT_JS
void rt_print_i64(int64_t v) { char b[24]; kx_i64_dec(b, v); fputs(b, stdout); }
static void fmt_double(char *buf, size_t n, double d) { fmt_fp(buf, n, d, 0); }
void rt_print_f64(double d) { char b[64]; fmt_double(b, sizeof b, d); fputs(b, stdout); }
void rt_print_f32(float d) { char b[64]; fmt_fp(b, sizeof b, d, 1); fputs(b, stdout); }
void rt_print_u64(uint64_t v) { char b[24]; kx_u64_dec(b, v); fputs(b, stdout); }
#endif
/* Kotlin String.hashCode over the UTF-16 code units of a UTF-8 string. */
int32_t rt_str_hash(const char *s) {
    uint32_t h = 0;
    if (!s) return 0;
    const unsigned char *p = (const unsigned char *)s;
    while (*p) {
        uint32_t c = *p++;
        if (c >= 0xF0 && p[0] && p[1] && p[2]) { c = ((c & 7) << 18) | ((p[0] & 63) << 12) | ((p[1] & 63) << 6) | (p[2] & 63); p += 3; }
        else if (c >= 0xE0 && p[0] && p[1]) { c = ((c & 15) << 12) | ((p[0] & 63) << 6) | (p[1] & 63); p += 2; }
        else if (c >= 0xC0 && p[0]) { c = ((c & 31) << 6) | (p[0] & 63); p += 1; }
        if (c >= 0x10000) { c -= 0x10000; h = h * 31 + (0xD800 + (c >> 10)); h = h * 31 + (0xDC00 + (c & 0x3FF)); }
        else h = h * 31 + c;
    }
    return (int32_t)h;
}
int32_t rt_double_hash(double d) {
    uint64_t b;
    if (d != d) b = 0x7ff8000000000000ULL; else { if (d == 0.0 && !__builtin_signbit(d)) d = 0.0; memcpy(&b, &d, 8); }
    return (int32_t)(b ^ (b >> 32));
}
/* Kotlin String.compareTo: difference of the first differing chars, else of the lengths (bytewise for non-ASCII). */
int32_t rt_str_cmp(const char *a, const char *b) {
    const unsigned char *x = (const unsigned char *)(a ? a : ""), *y = (const unsigned char *)(b ? b : "");
    while (*x && *x == *y) { x++; y++; }
    if (*x && *y) return (int32_t)*x - (int32_t)*y;
    return (int32_t)strlen((const char *)x) - (int32_t)strlen((const char *)y);
}
int32_t rt_str_eq(const char *a, const char *b) { return a == b || (a && b && strcmp(a, b) == 0); }
void rt_print_bool(_Bool b) { fputs(b ? "true" : "false", stdout); }
void rt_newline(void) { putchar('\n'); }
static int utf8(char *b, int32_t c) {
    if (c < 0x80 || (c & 0xFF80) == 0xDC80) { b[0] = (char)c; return 1; } /* 0xDC80..0xDCFF: one byte of a character, as s[i] gives it */
    if (c < 0x800) { b[0] = (char)(0xC0 | c >> 6); b[1] = (char)(0x80 | (c & 63)); return 2; }
    b[0] = (char)(0xE0 | c >> 12); b[1] = (char)(0x80 | ((c >> 6) & 63)); b[2] = (char)(0x80 | (c & 63)); return 3;
}
void rt_print_char(int32_t c) { char b[4]; int n = utf8(b, c); fwrite(b, 1, (size_t)n, stdout); }

// ---- StringBuilder (reference counted; also used for templates) ----------
// Strings are char* with an 8-byte refcount just before the chars (literals: immortal, 2^62).

/* Reference counts and lengths of the runtime collections. --target=js (RT_JS) has no 64-bit integers: an int64_t
 * field is two words there, and every count or length update a carry chain. Kotlin sizes are Int and RT_SIZE_CHECK
 * keeps allocations under 2 GB, so 32 bits are enough; the count stays the first word, where NativeBackend's
 * rt_retain (32-bit header count on js) increments it. Other targets keep int64_t. */
#ifdef RT_JS
typedef int32_t rt_cnt;
#else
typedef int64_t rt_cnt;
#endif

typedef struct { rt_cnt rc; char *buf; size_t len, cap; } SB;

/* Initial StringBuilder buffer, and the open-addressing map's first table / dense-entry counts.
 * Slots are int64_t (I64_BYTES), not machine pointers. */
enum { SB_INIT_CAP = 32, MAP_INIT_CAP = 16, MAP_INIT_DENSE = 12, I64_BYTES = 8 };

static void *must_alloc(size_t n) {
    void *p = malloc(n ? n : 1);
    if (!p) rt_panic("OutOfMemoryError");
    return p;
}
static void *must_realloc(void *p, size_t n) {
    void *q = realloc(p, n ? n : 1);
    if (!q) rt_panic("OutOfMemoryError");
    return q;
}

/* The buffer keeps 8 spare bytes in front, so rt_sb_done can hand it over as a string without copying. */
SB *rt_sb_new(void) {
    SB *s = must_alloc(sizeof *s);
    s->rc = 1; s->cap = SB_INIT_CAP; s->len = 0;
    s->buf = (char *)must_alloc(s->cap + 8) + 8;
    s->buf[0] = 0; LK(LK_SB, 1); return s;
}
/* Grow so `len + n + 1` fits. A failed realloc used to leave a null buffer. The fast path in sb_reserve
 * is one compare; a size that wraps size_t is rejected here when growth runs, and doubling stops at SIZE_MAX/2. */
static void sb_grow(SB *s, size_t n) {
    if (n > SIZE_MAX - 1 || s->len > SIZE_MAX - 1 - n) rt_panic("OutOfMemoryError");
    while (s->len + n + 1 > s->cap) {
        if (s->cap > SIZE_MAX / 2) rt_panic("OutOfMemoryError");
        s->cap *= 2;
    }
    s->buf = (char *)must_realloc(s->buf - 8, s->cap + 8) + 8;
}
#ifdef RT_JS
/* One out-of-line growth path instead of a copy (with 64-bit size arithmetic) in every append. */
__attribute__((noinline)) static void sb_grow_ol(SB *s, size_t n) { sb_grow(s, n); }
static inline void sb_reserve(SB *s, size_t n) { if (s->len + n + 1 > s->cap) sb_grow_ol(s, n); }
#else
static inline void sb_reserve(SB *s, size_t n) { if (s->len + n + 1 > s->cap) sb_grow(s, n); }
#endif
static void sb_bytes(SB *s, const char *x, size_t n) { sb_reserve(s, n); memcpy(s->buf + s->len, x, n); s->len += n; s->buf[s->len] = 0; }
void rt_sb_str(SB *s, const char *x) { if (!x) x = "null"; sb_bytes(s, x, strlen(x)); }
void rt_sb_char(SB *s, int32_t c) { char b[4]; sb_bytes(s, b, (size_t)utf8(b, c)); }
#ifdef RT_JS
void rt_sb_i64(SB *s, int64_t v) { sb_reserve(s, 21); s->len += (size_t)js_i64_str(s->buf + s->len, v, 0); }
void rt_sb_u64(SB *s, uint64_t v) { sb_reserve(s, 21); s->len += (size_t)js_i64_str(s->buf + s->len, (int64_t)v, 1); }
#else
void rt_sb_i64(SB *s, int64_t v) {
    char b[24]; int i = 24; uint64_t u = v < 0 ? 0 - (uint64_t)v : (uint64_t)v;
    do { b[--i] = (char)('0' + u % 10); u /= 10; } while (u);
    if (v < 0) b[--i] = '-';
    sb_bytes(s, b + i, (size_t)(24 - i));
}
void rt_sb_u64(SB *s, uint64_t v) { char b[24]; int i = 24; do { b[--i] = (char)('0' + v % 10); v /= 10; } while (v); sb_bytes(s, b + i, (size_t)(24 - i)); }
#endif
static char *str_alloc(size_t len) {
    int64_t *h = malloc(8 + len + 1);
    if (!h) rt_panic("OutOfMemoryError");
    *h = 1; LK(LK_STR, 1);
    return (char *)(h + 1);
}
char *rt_sb_tostring(SB *s) { char *r = str_alloc(s->len); memcpy(r, s->buf, s->len + 1); return r; }
char *rt_str_from_c(const char *c) { if (!c) return NULL; size_t n = strlen(c); char *r = str_alloc(n); memcpy(r, c, n + 1); return r; }
/* Strings and primitive arrays: refcount at p - 8. */
void rt_hdr_retain(void *p) { if (p) ((int64_t *)p)[-1]++; }
void rt_str_release(char *p) {
    if (!p) return;
    int64_t *h = (int64_t *)p - 1;
    if (--*h == 0) { LK(LK_STR, -1); free(h); }
}
int64_t rt_sb_len(SB *s) { return (int64_t)s->len; }
/* Sign extended, like the load of a string's byte. The caller has checked `i`: a loop must not copy the text to read a character. */
int32_t rt_sb_byte(SB *s, int64_t i) { return (signed char)s->buf[i]; }
/* StringBuilder.setLength: truncates, or pads with '\0' (Kotlin pads with \u0000). */
void rt_sb_set_length(SB *s, int64_t n) {
#ifdef RT_JS
    if (n < 0) js_sb_len_oob(n);
#else
    if (n < 0) { err_begin(); err_s("java.lang.IndexOutOfBoundsException: length "); err_i64(n); fputc('\n', stderr); exit(1); }
#endif
    if ((size_t)n <= s->len) { s->len = (size_t)n; if (s->buf) s->buf[s->len] = 0; return; }
    char z = 0;
    while (s->len < (size_t)n) sb_bytes(s, &z, 1);
}
void rt_sb_release(SB *s) { if (!s || --s->rc > 0) return; LK(LK_SB, -1); free(s->buf - 8); free(s); }
#ifdef RT_JS
void rt_sb_f64(SB *s, double d) { sb_reserve(s, 25); s->len += (size_t)js_f64_str(s->buf + s->len, d); }
void rt_sb_f32(SB *s, float d) { sb_reserve(s, 25); s->len += (size_t)js_f32_str(s->buf + s->len, d); }
#else
void rt_sb_f64(SB *s, double d) { char b[64]; fmt_double(b, sizeof b, d); rt_sb_str(s, b); }
void rt_sb_f32(SB *s, float d) { char b[64]; fmt_fp(b, sizeof b, d, 1); rt_sb_str(s, b); }
#endif
void rt_sb_bool(SB *s, _Bool v) { rt_sb_str(s, v ? "true" : "false"); }
char *rt_sb_done(SB *s) { char *r = s->buf; ((int64_t *)r)[-1] = 1; LK(LK_SB, -1); LK(LK_STR, 1); free(s); return r; }

// ---- ArrayList (reference counted; elements stored as 64-bit slots) -------

typedef void (*release_fn)(void *);
/* The traced objects whose fields hold a collection of traced elements (an ArrayList or HashMap field of a
 * possibly cyclic class; NativeBackend stores call rt_list_hold / rt_list_own, overwrites and deaths
 * rt_list_disown). `owner` is one of them, the one the collector traverses the collection from (deferred RC)
 * and the one a release that leaves a single reference makes a possible root: with a count of 1 that owner
 * holds the only reference, and the release may have been the last way into a cycle through the collection
 * (an alias `val l = g.kids; l.add(g)` moves g into the list without decrementing it). When the owner drops
 * the collection, another holder takes over, so a collection shared by two objects is still collected once
 * one of them drops it. Invariant: no owner, no other holders. */
typedef struct { void *owner; void **more; int32_t n, cap; } Holders;
/* Deferred RC (epoch) only: `gc` is set once the list is stored in a field of a traced object, where the
 * concurrent collector can read it; from then on its storage is published with release stores and freed
 * with rt_gc_free_later, and every change the collector could see logs the owner as modified
 * (rt_gc_write_barrier), as a field store would. `ctrav`: the collector took over the element references of
 * the dead object it traversed the list from. */
typedef struct { rt_cnt rc; rt_cnt len, cap; int64_t *data; release_fn rel; Holders h; int32_t gc, ctrav; } List;
#define LD(x) __atomic_load_n(&(x), __ATOMIC_RELAXED)
#define LDA(x) __atomic_load_n(&(x), __ATOMIC_ACQUIRE)
#define ST(x, v) __atomic_store_n(&(x), (v), __ATOMIC_RELAXED)
#define STR(x, v) __atomic_store_n(&(x), (v), __ATOMIC_RELEASE)
#define OWNER_MOD(c) do { if (__builtin_expect((c)->gc, 0) && (c)->h.owner) rt_gc_write_barrier((c)->h.owner); } while (0)
/* A release left one reference: the owner's (if any). Deferred RC also logs it as modified (the hint does). */
#define OWNER_ONE(c) do { if ((c)->h.owner) rt_gc_root_hint((c)->h.owner); } while (0)

static void hold_add(Holders *h, void *obj) {
    if (!h->owner) { ST(h->owner, obj); return; }
    if (h->n == h->cap) {
        h->cap = h->cap ? h->cap * 2 : 2;
        h->more = realloc(h->more, (size_t)h->cap * sizeof *h->more);
        if (!h->more) rt_panic("OutOfMemoryError");
    }
    h->more[h->n++] = obj;
}
/* Removes one hold of obj; returns 1 if obj was the owner (then another holder, if any, takes over). */
static int hold_remove(Holders *h, void *obj) {
    if (h->owner == obj) { ST(h->owner, h->n ? h->more[--h->n] : NULL); return 1; }
    for (int32_t i = 0; i < h->n; i++) if (h->more[i] == obj) { h->more[i] = h->more[--h->n]; break; }
    return 0;
}
/* Deferred RC: set when a relo dropped a collection its object owned. Log entries may still name that object
 * (OWNER_MOD, rt_gc_root_hint), so the implementation keeps its memory until those logs are applied. */
int rt_relo_owner;

List *rt_list_new(release_fn rel) {
    List *l = malloc(sizeof *l);
    l->rc = 1; l->len = 0; l->cap = 0; l->data = NULL; l->rel = rel; l->h = (Holders){0}; l->gc = 0; l->ctrav = 0; LK(LK_LIST, 1);
    return l;
}
/* Grows a collector-visible list without realloc: the collector may still read the old storage. */
static __attribute__((noinline)) void list_grow_gc(List *l) {
    int64_t cap = l->cap ? l->cap * 2 : 10;
    int64_t *d = rt_gc_mem_alloc((size_t)cap * 8), *old = l->data;
    if (l->len) memcpy(d, old, (size_t)l->len * 8);
    STR(l->data, d); l->cap = cap;
    if (old) rt_gc_free_later(old);
}
void rt_list_add(List *l, int64_t v) {
    if (__builtin_expect(l->gc, 0)) {
        if (l->len == l->cap) list_grow_gc(l);
        ST(l->data[l->len], v); STR(l->len, l->len + 1);   /* element before length: the collector reads len first */
        OWNER_MOD(l);
        return;
    }
    if (l->len == l->cap) { l->cap = l->cap ? l->cap * 2 : 10; l->data = rt_gc_mem_realloc(l->data, (size_t)l->cap * 8); }
    l->data[l->len++] = v;
}
/* Out-of-line, cold error path of the bounds check: keeps the hot accessors below tiny. */
__attribute__((noinline, cold, noreturn)) static void bounds_fail(List *l, int64_t i) {
#ifdef RT_JS
    js_list_oob(i, l->len);
#else
    err_begin(); err_s("java.lang.IndexOutOfBoundsException: Index "); err_i64(i); err_s(" out of bounds for length "); err_i64((int64_t)l->len); fputc('\n', stderr);
    exit(1);
#endif
}
static inline void bounds(List *l, int64_t i) {
    /* One unsigned compare covers i < 0 and i >= len. */
    if (__builtin_expect((uint64_t)i >= (uint64_t)l->len, 0)) bounds_fail(l, i);
}
/* Hot accessors (called from inner loops, e.g. bench refpass): aligned to a 64-byte cache line so that
 * their placement does not depend on the size of unrelated runtime/GC code in front of them
 * (PR #3 shifted rt_list_get across a cache-line boundary: refpass 131.6 -> 145 ms). */
#define RT_HOT __attribute__((hot, aligned(64)))
RT_HOT int64_t rt_list_get(List *l, int64_t i) { bounds(l, i); return l->data[i]; }
RT_HOT int64_t rt_list_set(List *l, int64_t i, int64_t v) { bounds(l, i); int64_t o = l->data[i]; ST(l->data[i], v); OWNER_MOD(l); return o; }
RT_HOT int64_t rt_list_size(List *l) { return l->len; }
/* Removes and returns element i; ownership of a reference element moves to the caller. */
int64_t rt_list_remove_at(List *l, int64_t i) {
    bounds(l, i); int64_t o = l->data[i];
    if (__builtin_expect(l->gc, 0)) {
        /* word by word (memmove may tear a slot the collector reads), length last */
        for (int64_t j = i; j + 1 < l->len; j++) ST(l->data[j], l->data[j + 1]);
        STR(l->len, l->len - 1); OWNER_MOD(l);
        return o;
    }
    memmove(l->data + i, l->data + i + 1, (size_t)(l->len - i - 1) * 8); l->len--;
    return o;
}
static void list_free(List *l) {
    LK(LK_LIST, -1);
    free(l->h.more);   /* the collector reads only h.owner */
    if (l->gc) { rt_gc_free_later(l->data); rt_gc_free_later(l); } else { rt_gc_mem_free(l->data); free(l); }
}
void rt_list_release(List *l) {
    if (!l) return;
    if (l->rc > 1) {
        ST(l->rc, l->rc - 1);
        if (l->rc == 1) OWNER_ONE(l); else OWNER_MOD(l);   /* with one reference left the list becomes traversable */
        return;
    }
    if (l->rel) for (int64_t i = 0; i < l->len; i++) l->rel((void *)(intptr_t)l->data[i]);
    list_free(l);
}
/* Deferred RC: a retain of a list the collector may traverse (it then holds more than one reference). */
void rt_list_retain_gc(List *l) { if (l) { ST(l->rc, l->rc + 1); OWNER_MOD(l); } }
/* l is about to be stored in a field of traced object obj. */
void rt_list_hold(List *l, void *obj) { if (l) hold_add(&l->h, obj); }
/* Deferred RC: the same; obj logs itself as modified. */
void rt_list_own(List *l, void *obj) { if (l) { l->gc = 1; hold_add(&l->h, obj); } }
/* The field of obj that held l was overwritten or released (before the release of l). */
void rt_list_disown(List *l, void *obj) { if (l) hold_remove(&l->h, obj); }

/* Cycle collection through lists: a list held only by its object (count 1) is traversed as part of it, its
 * elements being that object's children (NativeBackend @trav). CollectWhite traverses garbage with
 * RT_TRAV_RELEASE: the collector then takes over the elements, so the dead object's relo frees only the memory
 * (rt_list_release_untraced). A list that was shared then is released normally, even if the relo of another
 * garbage object has meanwhile brought its count down to 1. */
void rt_list_trav(List *l, void (*visit)(void *)) {
    if (!l || l->rc != 1) return;
    if (rt_trav_mode == RT_TRAV_RELEASE) l->ctrav = 1;
    for (int64_t i = 0; i < l->len; i++) visit((void *)(intptr_t)l->data[i]);
}
void rt_list_release_untraced(List *l) {
    if (!l) return;
    if (!l->ctrav) { rt_list_release(l); return; }
    list_free(l);
}
/* Deferred RC (the collector runs next to the mutator): traversed only from its owner and while that holds
 * the only reference; both can change concurrently, but every such change logs the owner as modified, so a
 * detection that saw the old state fails its Delta test. Length before storage before elements (acquire),
 * the order list_grow_gc / rt_list_add publish them in; old storage stays valid (rt_gc_free_later). */
void rt_list_trav_owned(List *l, void *owner, void (*visit)(void *)) {
    if (!l) return;
    int ok;
    if (rt_trav_mode == RT_TRAV_FREE) ok = l->ctrav;
    else {
        ok = LD(l->h.owner) == owner && LD(l->rc) == 1;
        if (rt_trav_mode == RT_TRAV_RELEASE) ST(l->ctrav, ok);
    }
    if (!ok) return;
    int64_t n = LDA(l->len); int64_t *d = LDA(l->data);
    for (int64_t i = 0; i < n; i++) visit((void *)(intptr_t)LD(d[i]));
}
/* Deferred RC: relo of the dead owner (or holder) of l. */
void rt_list_release_owned(List *l, void *obj) {
    if (!l) return;
    if (hold_remove(&l->h, obj)) rt_relo_owner = 1;
    if (l->ctrav) list_free(l); else rt_list_release(l);
}

// ---- primitive arrays: pointer to { int64 length; elements... }, refcount at -8 ----

void *rt_arr_new(int64_t n, int64_t elem) {
    if (n < 0) rt_panic("NegativeArraySizeException");
#ifdef RT_SIZE_CHECK
    /* --target=js: the heap is below 2 GB, and a byte size beyond 32-bit size_t (or near it: libc.c rounds chunk
     * sizes up) would wrap around to a small allocation. */
    if ((uint64_t)n > (SIZE_MAX / 2 - 16) / (uint64_t)elem) rt_panic("OutOfMemoryError");
#endif
    int64_t *p = rt_gc_mem_calloc(16 + (size_t)n * (size_t)elem); /* { rc, length, elements } */
    if (!p) rt_panic("OutOfMemoryError");
    p[0] = 1; p[1] = n; LK(LK_ARR, 1);
    return p + 1;
}
void rt_arr_release(void *a) {
    if (!a) return;
    int64_t *h = (int64_t *)a - 1;
    if (--*h == 0) { LK(LK_ARR, -1); rt_gc_mem_free(h); }
}

#ifndef RT_JS
void rt_oob(int64_t i, int64_t len) {
    err_begin(); err_s("kotlin.ArrayIndexOutOfBoundsException: Index "); err_i64(i); err_s(" out of bounds for length "); err_i64(len); fputc('\n', stderr);
    exit(1);
}
#endif

// ---- HashMap<primitive|String, primitive>: open addressing, linear probing --------
// String keys (`skeys`): the slot holds the string pointer (retained by the map), hashed and compared by content.

/* Insertion-ordered hash map (iteration follows insertion, as LinkedHashMap / mutableMapOf).
 * Entries live in dense arrays keys/vals/used (n entries, room for dcap; a removed entry keeps its place with
 * used = 0 until the next rehash compacts them). idx is an open-addressing table of cap slots holding an entry
 * index, EMPTY or TOMB. */
typedef struct { rt_cnt rc; rt_cnt size, cap; int64_t *keys, *vals; uint8_t *used; int32_t skeys; release_fn vrel;
                 rt_cnt n, dcap, tombs; int64_t *idx; Holders h; int32_t gc, ctrav; } Map;
// Reference values (`vrel` set): the map owns one reference per value; overwrites and the map release drop it.
// `h`, `gc`, `ctrav`: as for List. The concurrent collector reads n, used and vals, never
// keys or idx: an entry's value is stored before its used flag and the flag before n (release), so a collector
// that sees a flag set sees its value; a gc map copies vals and used when they grow instead of reallocating them,
// and frees the old blocks with rt_gc_free_later.
#define MAP_EMPTY (-1)
#define MAP_TOMB (-2)

static inline uint64_t map_hash(int64_t k) {
    uint64_t x = (uint64_t)k;
    x ^= x >> 33; x *= 0xff51afd7ed558ccdULL; x ^= x >> 33;
    return x;
}
static inline uint64_t map_hash_str(const char *s) {
    uint64_t h = 1469598103934665603ULL;
    for (; *s; s++) { h ^= (uint8_t)*s; h *= 1099511628211ULL; }
    return h ^ (h >> 32);
}
static inline uint64_t map_hash_of(Map *m, int64_t k) { return m->skeys ? map_hash_str((const char *)(intptr_t)k) : map_hash(k); }
static inline int map_eq(Map *m, int64_t a, int64_t b) { return m->skeys ? strcmp((const char *)(intptr_t)a, (const char *)(intptr_t)b) == 0 : a == b; }
Map *rt_map_new(void) {
    Map *m = must_alloc(sizeof *m);
    m->skeys = 0; m->vrel = NULL; m->h = (Holders){0}; m->gc = 0; m->ctrav = 0;
    m->rc = 1; m->size = 0; m->cap = MAP_INIT_CAP; m->n = 0; m->dcap = MAP_INIT_DENSE; m->tombs = 0;
    m->keys = must_alloc((size_t)MAP_INIT_DENSE * (size_t)I64_BYTES);
    m->vals = rt_gc_mem_alloc((size_t)MAP_INIT_DENSE * (size_t)I64_BYTES);
    if (!m->vals) rt_panic("OutOfMemoryError");
    m->used = must_alloc((size_t)MAP_INIT_DENSE);
    m->idx = must_alloc((size_t)MAP_INIT_CAP * (size_t)I64_BYTES);
    for (int i = 0; i < MAP_INIT_CAP; i++) m->idx[i] = MAP_EMPTY;
    LK(LK_MAP, 1);
    return m;
}
Map *rt_smap_new(void) { Map *m = rt_map_new(); m->skeys = 1; return m; }
Map *rt_map_with_vrel(Map *m, release_fn rel) { m->vrel = rel; return m; }
/* Slot of key k in idx, or -1 - (first free slot for inserting it). */
static int64_t map_slot(Map *m, int64_t k) {
    uint64_t mask = (uint64_t)m->cap - 1, i = map_hash_of(m, k) & mask;
    int64_t freeSlot = -1;
    for (;;) {
        int64_t e = m->idx[i];
        if (e == MAP_EMPTY) return -1 - (freeSlot >= 0 ? freeSlot : (int64_t)i);
        if (e == MAP_TOMB) { if (freeSlot < 0) freeSlot = (int64_t)i; }
        else if (map_eq(m, m->keys[e], k)) return (int64_t)i;
        i = (i + 1) & mask;
    }
}
/* Rebuilds idx (cap slots) over the live entries, compacting the dense arrays. */
static void map_rehash(Map *m, int64_t cap) {
    int64_t w = 0;
    for (int64_t r = 0; r < m->n; r++) if (m->used[r]) { m->keys[w] = m->keys[r]; ST(m->vals[w], m->vals[r]); STR(m->used[w], 1); w++; }
    STR(m->n, w); m->tombs = 0;
    free(m->idx); m->cap = cap; m->idx = malloc((size_t)cap * (size_t)I64_BYTES);
    if (!m->idx) rt_panic("OutOfMemoryError");
    for (int64_t i = 0; i < cap; i++) m->idx[i] = MAP_EMPTY;
    uint64_t mask = (uint64_t)cap - 1;
    for (int64_t e = 0; e < m->n; e++) { uint64_t i = map_hash_of(m, m->keys[e]) & mask; while (m->idx[i] != MAP_EMPTY) i = (i + 1) & mask; m->idx[i] = e; }
}
/* Doubles the dense arrays. A gc map copies all of the old ones (also the entries past n a collector with a stale n
 * may still read) into zeroed blocks, then publishes values before flags. */
static void map_grow_dense(Map *m) {
    int64_t old = m->dcap;
    if (m->dcap > INT64_MAX / 2) rt_panic("OutOfMemoryError");
    m->dcap *= 2;
    m->keys = must_realloc(m->keys, (size_t)m->dcap * (size_t)I64_BYTES);
    if (!m->gc) {
        m->used = must_realloc(m->used, (size_t)m->dcap);
        m->vals = rt_gc_mem_realloc(m->vals, (size_t)m->dcap * (size_t)I64_BYTES);
        if (!m->vals) rt_panic("OutOfMemoryError");
        return;
    }
    int64_t *v = rt_gc_mem_calloc((size_t)m->dcap * (size_t)I64_BYTES); uint8_t *u = calloc((size_t)m->dcap, 1);
    if (!v || !u) rt_panic("OutOfMemoryError");
    memcpy(v, m->vals, (size_t)old * (size_t)I64_BYTES); memcpy(u, m->used, (size_t)old);
    int64_t *ov = m->vals; uint8_t *ou = m->used;
    STR(m->vals, v); STR(m->used, u);
    rt_gc_free_later(ov); rt_gc_free_later(ou);
}
void rt_map_put(Map *m, int64_t k, int64_t v) {
    int64_t s = map_slot(m, k);
    if (s >= 0) {
        int64_t e = m->idx[s], o = m->vals[e];
        ST(m->vals[e], v); OWNER_MOD(m);
        if (m->vrel) m->vrel((void *)(intptr_t)o);
        return;
    }
    if ((m->size + m->tombs + 1) * 4 > m->cap * 3 || m->n == m->dcap) {
        if (m->n == m->dcap && m->size * 2 < m->n) map_rehash(m, m->cap); /* many removed entries: compact */
        if (m->n == m->dcap) map_grow_dense(m);
        if ((m->size + m->tombs + 1) * 4 > m->cap * 3) map_rehash(m, (m->size + 1) * 4 > m->cap * 3 ? m->cap * 2 : m->cap);
        s = map_slot(m, k);
    }
    int64_t e = m->n;
    m->keys[e] = k; ST(m->vals[e], v); STR(m->used[e], 1); STR(m->n, e + 1); m->size++;
    if (m->idx[-1 - s] == MAP_TOMB) m->tombs--;
    m->idx[-1 - s] = e;
    if (m->skeys) rt_hdr_retain((void *)(intptr_t)k);
    OWNER_MOD(m);
}
int32_t rt_map_contains(Map *m, int64_t k) { return map_slot(m, k) >= 0; }
int64_t rt_map_get_or(Map *m, int64_t k, int64_t d) { int64_t s = map_slot(m, k); return s >= 0 ? m->vals[m->idx[s]] : d; }
int64_t rt_map_get(Map *m, int64_t k) {
    int64_t s = map_slot(m, k);
    if (s < 0) {
#ifdef RT_JS
        js_map_no_key(m->skeys, k);
#else
        err_begin(); err_s("java.lang.NullPointerException: key ");
        if (m->skeys) err_s((const char *)(intptr_t)k); else err_i64(k);
        err_s(" not in map\n");
        exit(1);
#endif
    }
    return m->vals[m->idx[s]];
}
/* Removes k; returns its value (the map's reference passes to the caller) or d when absent. */
int64_t rt_map_remove(Map *m, int64_t k, int64_t d) {
    int64_t s = map_slot(m, k);
    if (s < 0) return d;
    int64_t e = m->idx[s], v = m->vals[e];
    m->idx[s] = MAP_TOMB; m->tombs++; ST(m->used[e], 0); m->size--;
    if (m->skeys) rt_str_release((char *)(intptr_t)m->keys[e]);
    OWNER_MOD(m);
    return v;
}
void rt_map_clear(Map *m) {
    int64_t n = m->n;
    STR(m->n, 0); m->size = 0; m->tombs = 0;
    for (int64_t i = 0; i < m->cap; i++) m->idx[i] = MAP_EMPTY;
    OWNER_MOD(m);
    for (int64_t e = 0; e < n; e++) if (m->used[e]) {
        if (m->skeys) rt_str_release((char *)(intptr_t)m->keys[e]);
        if (m->vrel) m->vrel((void *)(intptr_t)m->vals[e]);
    }
}
int64_t rt_map_size(Map *m) { return m->size; }
/* Iteration over entry positions 0 until rt_map_end, skipping dead ones (insertion order). */
int64_t rt_map_end(Map *m) { return m->n; }
int32_t rt_map_live(Map *m, int64_t e) { return m->used[e]; }
int64_t rt_map_key_at(Map *m, int64_t e) { return m->keys[e]; }
int64_t rt_map_val_at(Map *m, int64_t e) { return m->vals[e]; }
/* Memory only: keys are released here, values by the caller (or by the collector). */
static void map_free(Map *m) {
    LK(LK_MAP, -1);
    free(m->h.more);
    if (m->skeys) for (int64_t e = 0; e < m->n; e++) if (m->used[e]) rt_str_release((char *)(intptr_t)m->keys[e]);
    free(m->keys); free(m->idx);
    if (m->gc) { rt_gc_free_later(m->vals); rt_gc_free_later(m->used); rt_gc_free_later(m); }
    else { rt_gc_mem_free(m->vals); free(m->used); free(m); }
}
void rt_map_release(Map *m) {
    if (!m) return;
    if (m->rc > 1) {
        ST(m->rc, m->rc - 1);
        if (m->rc == 1) OWNER_ONE(m); else OWNER_MOD(m);
        return;
    }
    if (m->vrel) for (int64_t e = 0; e < m->n; e++) if (m->used[e]) m->vrel((void *)(intptr_t)m->vals[e]);
    map_free(m);
}
/* Cycle collection through map values: like rt_list_trav / rt_list_release_untraced. */
void rt_map_trav(Map *m, void (*visit)(void *)) {
    if (!m || m->rc != 1 || !m->vrel) return;
    if (rt_trav_mode == RT_TRAV_RELEASE) m->ctrav = 1;
    for (int64_t e = 0; e < m->n; e++) if (m->used[e]) visit((void *)(intptr_t)m->vals[e]);
}
void rt_map_release_untraced(Map *m) {
    if (!m) return;
    if (!m->ctrav) { rt_map_release(m); return; }
    map_free(m);
}
/* Deferred RC: like rt_list_trav_owned. n, then used flags, then values: the reverse of their publication. */
void rt_map_trav_owned(Map *m, void *owner, void (*visit)(void *)) {
    if (!m || !m->vrel) return;
    int ok;
    if (rt_trav_mode == RT_TRAV_FREE) ok = m->ctrav;
    else {
        ok = LD(m->h.owner) == owner && LD(m->rc) == 1;
        if (rt_trav_mode == RT_TRAV_RELEASE) ST(m->ctrav, ok);
    }
    if (!ok) return;
    int64_t n = LDA(m->n); uint8_t *used = LDA(m->used); int64_t *vals = LDA(m->vals);
    for (int64_t e = 0; e < n; e++) if (LDA(used[e])) visit((void *)(intptr_t)LD(vals[e]));
}
void rt_map_retain_gc(Map *m) { if (m) { ST(m->rc, m->rc + 1); OWNER_MOD(m); } }
void rt_map_hold(Map *m, void *obj) { if (m) hold_add(&m->h, obj); }
void rt_map_own(Map *m, void *obj) { if (m) { m->gc = 1; hold_add(&m->h, obj); } }
void rt_map_disown(Map *m, void *obj) { if (m) hold_remove(&m->h, obj); }
void rt_map_release_owned(Map *m, void *obj) {
    if (!m) return;
    if (hold_remove(&m->h, obj)) rt_relo_owner = 1;
    if (m->ctrav) map_free(m); else rt_map_release(m);
}

// Object allocation, reference counting slow paths and the cycle collector live in compiler/gc/ (zgc.h).


