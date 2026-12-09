/* Handles and weak handles used from threads other than the one that runs Kotlin. POSIX threads only. */
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stddef.h>
#include "zkarc.h"

#define THREADS 8
static pthread_t workers[THREADS];
static zk_arc_handle *shared;
static zk_arc_weak *shared_weak;
static int32_t rounds;
static atomic_int upgrades, misses, wrong_owner;

/* Every worker repeatedly takes and drops its own strong handle, and tries to upgrade the weak one. */
static void *storm(void *arg) {
    (void)arg;
    if (zk_arc_is_owner_thread()) atomic_fetch_add(&wrong_owner, 1);
    for (int32_t i = 0; i < rounds; i++) {
        zk_arc_handle *mine = zk_arc_handle_retain(shared);
        zk_arc_weak *w = zk_arc_weak_retain(shared_weak);
        zk_arc_handle *up = zk_arc_weak_upgrade(w);
        if (up) { atomic_fetch_add(&upgrades, 1); zk_arc_handle_release(up); }
        else atomic_fetch_add(&misses, 1);
        zk_arc_weak_release(w);
        zk_arc_handle_release(mine);
    }
    return NULL;
}

/* Takes its own handle: the caller keeps and disposes the one it passed. */
void th_start(void *handle, int32_t n) {
    shared = zk_arc_handle_retain((zk_arc_handle *)handle);
    shared_weak = zk_arc_weak_from_handle(shared);
    rounds = n;
    atomic_store(&upgrades, 0);
    atomic_store(&misses, 0);
    for (int i = 0; i < THREADS; i++) pthread_create(&workers[i], NULL, storm, NULL);
}

int32_t th_join(void) {
    for (int i = 0; i < THREADS; i++) pthread_join(workers[i], NULL);
    return atomic_load(&upgrades);
}

int32_t th_misses(void) { return atomic_load(&misses) + 1000000 * atomic_load(&wrong_owner); }

static void *drop_last(void *arg) {
    zk_arc_handle_release((zk_arc_handle *)arg);
    return NULL;
}

/* Releases the registry's handle on another thread and waits for it: if that was the last reference, the
 * object is now queued for the owner thread, not destroyed. */
void th_release_elsewhere(void) {
    pthread_t t;
    pthread_create(&t, NULL, drop_last, shared);
    pthread_join(t, NULL);
    shared = NULL;
}

/* 1 while the object can still be reached through the weak handle. */
int32_t th_alive(void) {
    zk_arc_handle *h = zk_arc_weak_upgrade(shared_weak);
    if (!h) return 0;
    zk_arc_handle_release(h);
    return 1;
}

static void *upgrade_elsewhere(void *arg) {
    zk_arc_handle *h = zk_arc_weak_upgrade(shared_weak);
    *(int32_t *)arg = h != NULL;
    if (h) zk_arc_handle_release(h);
    return NULL;
}

int32_t th_alive_elsewhere(void) {
    pthread_t t;
    int32_t alive = 0;
    pthread_create(&t, NULL, upgrade_elsewhere, &alive);
    pthread_join(t, NULL);
    return alive;
}

void th_forget(void) {
    zk_arc_weak_release(shared_weak);
    shared_weak = NULL;
}

int64_t th_deferred(void) {
    zk_arc_stats_t s;
    zk_arc_stats(&s);
    return (int64_t)s.deferred_destroys;
}

int64_t th_live_records(void) {
    zk_arc_stats_t s;
    zk_arc_stats(&s);
    return (int64_t)s.control_blocks_live;
}
