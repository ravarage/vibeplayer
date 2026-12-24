/* Run by tools/native_test.sh. */
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include "../../main/cpp/text.h"

/* Exact buffers, so that the sanitizer sees one unit too many. */
static void wide(const char *text, const uint16_t *want, size_t n) {
    size_t length = strlen(text);
    char *in = malloc(length + 1);
    uint16_t *out = malloc(length * sizeof(uint16_t) + 1);
    memcpy(in, text, length + 1);
    size_t got = utf8_to_utf16(in, out);
    if (got != n || memcmp(out, want, n * sizeof(uint16_t))) {
        printf("FAILED: %s: %zu units instead of %zu\n", text, got, n);
        exit(1);
    }
    free(in);
    free(out);
}
#define WIDE(text, ...) do { uint16_t want[] = {__VA_ARGS__}; wide(text, want, sizeof(want) / sizeof(*want)); } while (0)

static void same(const char *text) {
    uint16_t middle[256];
    size_t n = utf8_to_utf16(text, middle);
    char *out = malloc(3 * n + 1);
    utf16_to_utf8(middle, n, out);
    assert(strcmp(text, out) == 0);
    free(out);
}

static void hidden(const char *text, const char *want) {
    char buffer[256];
    strcpy(buffer, text);
    hide_sign_in(buffer);
    assert(strcmp(buffer, want) == 0);
}

int main(void) {
    assert(is_ascii("vo=gpu") && !is_ascii("caf\xC3\xA9"));
    WIDE("a\xC3\xA9\xE2\x82\xAC", 'a', 0xE9, 0x20AC);
    WIDE("\xF0\x9F\x8E\xAC", 0xD83C, 0xDFAC);
    WIDE("caf\xE9", 'c', 'a', 'f', 0xFFFD);                 /* Latin-1, at the very end */
    WIDE("\xE9t\xE9", 0xFFFD, 't', 0xFFFD);
    WIDE("\xF0\x9F\x8E", 0xFFFD, 0xFFFD, 0xFFFD);           /* cut off */
    WIDE("\xC0\xAF", 0xFFFD, 0xFFFD);                       /* longer than needed */
    WIDE("\xE0\x80\xAF", 0xFFFD, 0xFFFD, 0xFFFD);
    WIDE("\xED\xA0\x80", 0xFFFD, 0xFFFD, 0xFFFD);           /* half a pair */
    WIDE("\xF4\x90\x80\x80", 0xFFFD, 0xFFFD, 0xFFFD, 0xFFFD);
    WIDE("\xFF" "a", 0xFFFD, 'a');
    same("");
    same("/storage/emulated/0/Movies/\xF0\x9F\x8E\xAC \xD9\x81\xDB\x8C\xD9\x84\xD9\x85 \xE6\x98\xA0\xE7\x94\xBB.mkv");
    same("\x7F\xC2\x80\xDF\xBF\xE0\xA0\x80\xEF\xBF\xBF\xF0\x90\x80\x80\xF4\x8F\xBF\xBF");
    char out[16];
    uint16_t half[] = {0xD83C, 'a', 0xDFAC, 0xD83C};
    utf16_to_utf8(half, 4, out);
    assert(strcmp(out, "\xEF\xBF\xBD" "a\xEF\xBF\xBD\xEF\xBF\xBD") == 0);
    hidden("Opening https://me:p@ss@host/a@b.mkv, ftp://you:x@h", "Opening https://***@host/a@b.mkv, ftp://***@h");
    hidden("https://host/film.mkv", "https://host/film.mkv");
    puts("ok");
    return 0;
}
