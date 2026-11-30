#include "callbacks.h"

int32_t cb_apply(cb_unop f, int32_t x) { return f(x) + f(x + 1); }
int64_t cb_fold(int64_t (*step)(int64_t, int32_t), int32_t n) {
    int64_t acc = 0;
    for (int32_t i = 1; i <= n; i++) acc = step(acc, i);
    return acc;
}
void cb_each(void (*visit)(int32_t), int32_t n) { for (int32_t i = 1; i <= n; i++) visit(i); }
double cb_twice(double (*f)(double), double x) { return f(f(x)); }
int32_t cb_compose(cb_unop f, cb_unop g, int32_t x) { return f(g(x)); }
