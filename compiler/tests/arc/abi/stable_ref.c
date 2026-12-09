/* A C event registry that stores Kotlin callbacks with their user_data: the object behind user_data stays alive
 * for as long as C holds the handle, and is destroyed when C lets go of the last one. */
#include <stdint.h>
#include <stddef.h>
#include "zkarc.h"

typedef int32_t (*event_fn)(void *user, int32_t value);

#define SLOTS 8
static struct { event_fn fn; zk_arc_handle *user; } slots[SLOTS];
static zk_arc_weak *watched;

int32_t reg_abi(void) { return (int32_t)zk_arc_abi_version() == ZKARC_ABI_VERSION && zk_arc_is_owner_thread(); }

/* Takes its own handle, so the Kotlin side may dispose its StableRef right after registering. */
int32_t reg_add(void *fn, void *user) {
    for (int32_t i = 0; i < SLOTS; i++)
        if (!slots[i].fn) {
            slots[i].fn = (event_fn)fn;
            slots[i].user = zk_arc_handle_retain((zk_arc_handle *)user);
            return i;
        }
    return -1;
}

int32_t reg_fire(int32_t value) {
    int32_t sum = 0;
    for (int32_t i = 0; i < SLOTS; i++)
        if (slots[i].fn) sum += slots[i].fn(slots[i].user, value);
    return sum;
}

void reg_remove(int32_t slot) {
    zk_arc_handle_release(slots[slot].user);
    slots[slot].fn = NULL;
    slots[slot].user = NULL;
}

void reg_watch(void *user) {
    if (watched) zk_arc_weak_release(watched);
    watched = zk_arc_weak_from_handle((zk_arc_handle *)user);
}

/* 1 while the watched object is alive: the upgrade is the only safe way for C to look at it. */
int32_t reg_watched_alive(void) {
    zk_arc_handle *h = watched ? zk_arc_weak_upgrade(watched) : NULL;
    if (!h) return 0;
    zk_arc_handle_release(h);
    return 1;
}

void reg_unwatch(void) {
    if (watched) zk_arc_weak_release(watched);
    watched = NULL;
}

int64_t reg_live_records(void) {
    zk_arc_stats_t s;
    zk_arc_stats(&s);
    return (int64_t)s.control_blocks_live;
}
