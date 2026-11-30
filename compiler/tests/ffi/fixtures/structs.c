#include "structs.h"

int32_t rect_area(const struct rect *r) { return (r->hi.x - r->lo.x) * (r->hi.y - r->lo.y); }
pt pt_make(int32_t x, int32_t y) { pt p = {x, y}; return p; }
int32_t pt_dot(pt a, pt b) { return a.x * b.x + a.y * b.y; }
struct rect rect_grow(struct rect r, int32_t d) {
    r.lo.x -= d; r.lo.y -= d; r.hi.x += d; r.hi.y += d;
    return r;
}
