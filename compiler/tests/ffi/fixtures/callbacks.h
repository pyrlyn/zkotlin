/* Callbacks for kxbindgen --callbacks: a C function-pointer parameter becomes a Kotlin function type.
 * Lambdas may capture; they are valid only while the C call runs (C must not keep the pointer). */
#ifndef CALLBACKS_H
#define CALLBACKS_H
#include <stdint.h>
typedef int32_t (*cb_unop)(int32_t);
int32_t cb_apply(cb_unop f, int32_t x);
int64_t cb_fold(int64_t (*step)(int64_t, int32_t), int32_t n);
void cb_each(void (*visit)(int32_t), int32_t n);
double cb_twice(double (*f)(double), double x);
int32_t cb_compose(cb_unop f, cb_unop g, int32_t x);
#endif
