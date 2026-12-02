/* C strings for kxbindgen --strings: `const char *` parameters become Kotlin String (borrowed for the
 * call), a `const char *` result becomes String? (copied; C keeps the memory). `char *` stays CPointer
 * because C may write through it or hand ownership to the caller. */
#ifndef STRINGS_H
#define STRINGS_H
#include <stddef.h>
typedef const char *kx_cstr;
int str_len(const char *s);
int str_td_len(kx_cstr s);
const char *str_greet(void);
const char *str_maybe(int want);
const char *str_echo(const char *s);
int str_count(const char *s, char c);
size_t str_join_len(const char *a, const char *b);
char *str_dup_upper(const char *s);
void str_free(char *p);
int str_live(void);
#endif
