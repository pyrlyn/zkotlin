#include "strings.h"
#include <ctype.h>
#include <stdlib.h>
#include <string.h>

enum { ECHO_CAP = 256 };
static char echo_buf[ECHO_CAP];
static int live;

int str_len(const char *s) { return (int)strlen(s); }
int str_td_len(kx_cstr s) { return (int)strlen(s); }
const char *str_greet(void) { return "hello from C"; }
const char *str_maybe(int want) { return want ? "present" : NULL; }
const char *str_echo(const char *s) {
    strncpy(echo_buf, s, ECHO_CAP - 1);
    echo_buf[ECHO_CAP - 1] = 0;
    return echo_buf;
}
int str_count(const char *s, char c) {
    int n = 0;
    for (; *s; s++) n += *s == c;
    return n;
}
size_t str_join_len(const char *a, const char *b) { return strlen(a) + strlen(b); }
char *str_dup_upper(const char *s) {
    size_t n = strlen(s);
    char *r = malloc(n + 1);
    for (size_t i = 0; i <= n; i++) r[i] = (char)toupper((unsigned char)s[i]);
    live++;
    return r;
}
void str_free(char *p) { free(p); live--; }
int str_live(void) { return live; }
