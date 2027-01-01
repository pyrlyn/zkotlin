/* runtime.c with an allocator that fails: creating and growing an ArrayList must end with an OutOfMemoryError, not with
 * a write through a null pointer. The argument selects the allocation that fails; run.sh checks exit code and message. */
#include "zgc.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
static int fail;
static void *t_malloc(size_t n) { return fail ? NULL : malloc(n); }
static void *t_realloc(void *p, size_t n) { return fail ? NULL : realloc(p, n); }
/* The Zig collectors, and --memory=arc, hand out what the allocator returns, so the runtime has to check it. */
#define malloc t_malloc
#define rt_gc_mem_alloc t_malloc
#define rt_gc_mem_realloc t_realloc
#include "../../runtime/runtime.c"

int main(int argc, char **argv) {
    const char *what = argc > 1 ? argv[1] : "";
    if (!strcmp(what, "new")) { fail = 1; rt_list_new(NULL); }
    else if (strcmp(what, "grow") && strcmp(what, "gc")) return 2;
    List *l = rt_list_new(NULL);
    if (!strcmp(what, "gc")) l->gc = 1; /* owned by an object of the collector: list_grow_gc */
    for (int i = 0; i < 10; i++) rt_list_add(l, i);
    if (l->len != 10 || l->data[9] != 9) return 3;
    fail = 1;
    rt_list_add(l, 10);
    return 4; /* not reached */
}
