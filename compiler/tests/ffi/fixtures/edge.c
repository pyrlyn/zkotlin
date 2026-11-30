#include "edge.h"

my_i32b edge_id(my_i32 x) { return x + 1; }
ip edge_ip(void) { return 0; }
unsigned edge_u(unsigned int a, uint32_t b, unsigned long c, unsigned long long d, uint64_t e) {
    (void)c; (void)d; (void)e;
    return a + b;
}
size_t edge_sz(ssize_t n, intptr_t p, uintptr_t u) { (void)p; (void)u; return (size_t)n; }
bool edge_flag(_Bool b) { return !b; }
float edge_f(float x, double y) { (void)y; return x; }
void edge_void(void) {}
char *edge_cstr(const char *s) { return (char *)s; }
const int *edge_cip(int *p, void *v, const void *cv) { (void)v; (void)cv; return p; }
int edge_arr(int xs[4]) { return xs[0]; }
int edge_noname(int a, long b) { return a + (int)b; }
int fun(int a, int b) { return a + b; }
int object(int class) { return class + 10; }
