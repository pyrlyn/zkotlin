/* Structs for kxbindgen --structs: a Kotlin view class per struct (field get/set through generated C
 * accessors), nested structs as views into the parent, fixed arrays with checked index, and by-value
 * parameters / results through a generated C shim. */
#ifndef STRUCTS_H
#define STRUCTS_H
#include <stdbool.h>
#include <stdint.h>
typedef struct { int32_t x, y; } pt;
struct rect {
    pt lo;
    pt hi;
    int32_t tags[3];
    double weight;
    bool solid;
};
int32_t rect_area(const struct rect *r);
pt pt_make(int32_t x, int32_t y);
int32_t pt_dot(pt a, pt b);
struct rect rect_grow(struct rect r, int32_t d);
#endif
