/* Text between mpv and Java, without anything of Android so that tools/native_test.sh can test it.
 * JNI's own functions speak "modified UTF-8" and trust their input; titles in old files are often not UTF-8 at all. */
#ifndef VIBE_TEXT_H
#define VIBE_TEXT_H

#include <stddef.h>
#include <stdint.h>
#include <string.h>

static int is_ascii(const char *text) {
    for (; *text; text++) if ((unsigned char)*text >= 0x80) return 0;
    return 1;
}

/* UTF-8 to UTF-16; every byte that is not UTF-8 becomes U+FFFD. [out] needs room for strlen(text) units. Returns how many it used. */
static size_t utf8_to_utf16(const char *text, uint16_t *out) {
    const unsigned char *s = (const unsigned char *)text;
    size_t n = 0;
    while (*s) {
        uint32_t c = *s;
        int more = c < 0x80 ? 0 : c >= 0xC2 && c < 0xE0 ? 1 : c >= 0xE0 && c < 0xF0 ? 2 : c >= 0xF0 && c < 0xF5 ? 3 : -1;
        if (more > 0) c &= 0x3F >> more;
        int i = 1;
        for (; i <= more && (s[i] & 0xC0) == 0x80; i++) c = c << 6 | (s[i] & 0x3F); /* the 0 at the end is no such byte */
        if (more < 0 || i <= more || (more == 2 && (c < 0x800 || (c >= 0xD800 && c < 0xE000))) || (more == 3 && (c < 0x10000 || c > 0x10FFFF))) {
            out[n++] = 0xFFFD;
            s++;
            continue;
        }
        s += more + 1;
        if (c >= 0x10000) {
            out[n++] = (uint16_t)(0xD800 + ((c - 0x10000) >> 10));
            c = 0xDC00 + ((c - 0x10000) & 0x3FF);
        }
        out[n++] = (uint16_t)c;
    }
    return n;
}

/* UTF-16 to UTF-8 with a 0 at the end; half a pair becomes U+FFFD. [out] needs room for 3 * length + 1 bytes. */
static void utf16_to_utf8(const uint16_t *text, size_t length, char *out) {
    for (size_t i = 0; i < length; i++) {
        uint32_t c = text[i];
        if (c >= 0xD800 && c < 0xE000) {
            if (c < 0xDC00 && i + 1 < length && text[i + 1] >= 0xDC00 && text[i + 1] < 0xE000) c = 0x10000 + ((c - 0xD800) << 10) + (text[++i] - 0xDC00);
            else c = 0xFFFD;
        }
        if (c < 0x80) {
            *out++ = (char)c;
            continue;
        }
        int more = c < 0x800 ? 1 : c < 0x10000 ? 2 : 3;
        *out++ = (char)((0xF00 >> (more + 1) & 0xFF) | c >> (6 * more)); /* 110xxxxx, 1110xxxx, 11110xxx */
        while (more--) *out++ = (char)(0x80 | (c >> (6 * more) & 0x3F));
    }
    *out = 0;
}

// mpv logs whole addresses: "https://user:password@host" becomes "https://***@host" in place.
static void hide_sign_in(char *text) {
    char *at = text;
    while ((at = strstr(at, "://"))) {
        char *start = at + 3;
        char *end = start + strcspn(start, "/?# \t\r\n'\"");
        char *sign = NULL;
        for (char *p = start; p < end; p++) if (*p == '@') sign = p;
        if (sign && sign - start >= 3) {
            memcpy(start, "***", 3);
            memmove(start + 3, sign, strlen(sign) + 1);
        }
        at = start;
    }
}

#endif
