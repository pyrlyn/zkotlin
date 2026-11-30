/* Edge cases for kxbindgen: unsigned and fixed-width integers, bool, pointers, enums,
 * integer macros (including a leading minus), typedefs, Kotlin keywords, and constructs
 * that stay comments (structs, varargs, function pointers, types with no Kotlin mapping). */
#ifndef EDGE_H
#define EDGE_H
#include <stdint.h>
#include <stddef.h>
#include <stdbool.h>
#include <sys/types.h>

typedef int32_t my_i32;
typedef my_i32 my_i32b;
typedef int *ip;

#define EDGE_NEG -3
#define EDGE_PAREN (42)
#define EDGE_HEX 0x10u
#define EDGE_COMMENT 7 // trailing comment, not a constant
#define EDGE_PLUS +8
#define EDGE_EXPR (1 + 2)
#define EDGE_FN(x) ((x))
#define EDGE_EMPTY
#define EDGE_STR "hi"
#define EDGE_ULL 0x100000000ULL

enum edge_e { EDGE_A = -1, EDGE_B, EDGE_BIG = 5, EDGE_C };

my_i32b edge_id(my_i32 x);
ip edge_ip(void);
unsigned edge_u(unsigned int a, uint32_t b, unsigned long c, unsigned long long d, uint64_t e);
uint8_t edge_u8(unsigned char c, int8_t s);
short edge_short(unsigned short s, int16_t a, uint16_t b);
size_t edge_sz(ssize_t n, intptr_t p, uintptr_t u);
bool edge_flag(_Bool b);
float edge_f(float x, double y);
void edge_void(void);
char *edge_cstr(const char *s);
const int *edge_cip(int *p, void *v, const void *cv);
int edge_fp(int (*cb)(int));
int edge_arr(int xs[4]);
int edge_var(int a, ...);
static inline int edge_inl(int x) { return x + 1; }
int edge_noname(int, long);
int fun(int val, int when);
int object(int class);
struct edge_st { int a; long b; };
#define val 1
#endif
