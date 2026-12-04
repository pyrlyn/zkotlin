/* Byte-for-byte differential oracle from the existing native formatter. */
#include <stdio.h>
#include <stdint.h>
#include <inttypes.h>
#include "../../../runtime/kxfmt.h"

static uint64_t next(uint64_t *s) { *s ^= *s << 13; *s ^= *s >> 7; *s ^= *s << 17; return *s; }
static void d(uint64_t bits) {
    double value; char text[64]; memcpy(&value, &bits, sizeof value);
    kx_fmt_fp(text, value, 0); printf("d%016" PRIx64 ":%s\n", bits, text);
}
static void f(uint32_t bits) {
    float value; char text[64]; memcpy(&value, &bits, sizeof value);
    kx_fmt_fp(text, (double)value, 1); printf("f%08" PRIx32 ":%s\n", bits, text);
}
int main(void) {
    const uint64_t de[] = {
        0, UINT64_C(0x8000000000000000), 1, UINT64_C(0x000fffffffffffff), UINT64_C(0x0010000000000000),
        UINT64_C(0x3f50624dd2f1a9fb), UINT64_C(0x3f50624dd2f1a9fc), UINT64_C(0x416312cfffffffff),
        UINT64_C(0x416312d000000000), UINT64_C(0x7fefffffffffffff), UINT64_C(0x7ff0000000000000),
        UINT64_C(0xfff0000000000000), UINT64_C(0x7ff8000000000000) };
    const uint32_t fe[] = {
        0, UINT32_C(0x80000000), 1, UINT32_C(0x007fffff), UINT32_C(0x00800000), UINT32_C(0x3a83126e),
        UINT32_C(0x3a83126f), UINT32_C(0x4b18967f), UINT32_C(0x4b189680), UINT32_C(0x7f7fffff),
        UINT32_C(0x7f800000), UINT32_C(0xff800000), UINT32_C(0x7fc00000) };
    for (size_t i=0;i<sizeof de/sizeof *de;i++) d(de[i]);
    for (size_t i=0;i<sizeof fe/sizeof *fe;i++) f(fe[i]);
    uint64_t state=UINT64_C(0x9e3779b97f4a7c15);
    for (int i=0;i<10000;i++) { d(next(&state)); f((uint32_t)next(&state)); }
}
