/* Lzma.java's decoder in C, for the launcher's import (LzmaFast.java; its own small library, libgamefiles.so): the same format, read
 * straight from the archive's descriptor. The hot loop keeps the coder in locals. Every length and distance is checked: the archive
 * is the player's, but it may be damaged. */
#include <jni.h>
#include <errno.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define IN (1 << 18)
#define HALF 1024
typedef uint16_t P;
typedef struct {
	int fd; int64_t at, packed; uint32_t ip, in; int short_in;   /* short_in: read past the end */
	uint8_t *dict; uint32_t size, pos, from, full; uint64_t turn;   /* the window; bytes written before its current turn */
	uint32_t range, code; int lc, lp, pb, state; uint32_t r0, r1, r2, r3, pending;
	int64_t left; int two, raw, end, bad; uint32_t chunk;
	P is_match[192], is_rep[12], g0[12], g1[12], g2[12], long0[192], slot[256], spec[128], align[16], len[514], rlen[514], lit[0x300 << 12];
	uint8_t ib[IN];
} Z;

static uint32_t next(Z *z) {
	if (z->ip == z->in) {
		size_t want = z->packed < IN ? (size_t)z->packed : IN; ssize_t k = 0;
		if (want) do k = pread(z->fd, z->ib, want, (off_t)z->at); while (k < 0 && errno == EINTR);
		if (k <= 0) { z->short_in = 1; return 0; }
		z->at += k; z->packed -= k; z->ip = 0; z->in = (uint32_t)k;
	}
	return z->ib[z->ip++];
}
static int props(Z *z, unsigned b) { if (b >= 225) return 0; z->lc = b % 9; b /= 9; z->lp = b % 5; z->pb = b / 5; return z->lc + z->lp <= 12; }
static void half(P *p, size_t n) { while (n--) *p++ = HALF; }
static void fresh(Z *z) {
	half(z->is_match, 192); half(z->is_rep, 12); half(z->g0, 12); half(z->g1, 12); half(z->g2, 12); half(z->long0, 192); half(z->slot, 256);
	half(z->spec, 128); half(z->align, 16); half(z->len, 514); half(z->rlen, 514); half(z->lit, (size_t)0x300 << (z->lc + z->lp));
	z->state = 0; z->r0 = z->r1 = z->r2 = z->r3 = z->pending = 0;
}
static int start(Z *z) { z->range = 0xffffffffu; z->code = 0; if (next(z)) return 0; for (int i = 0; i < 4; i++) z->code = z->code << 8 | next(z); return 1; }

#define NORM do { if (range < 1u << 24) { range <<= 8; code = code << 8 | (z->ip < z->in ? z->ib[z->ip++] : next(z)); } } while (0)
#define BIT(p, yes0, yes1) do { P *q_ = (p); uint32_t v_ = *q_, b_; NORM; b_ = (range >> 11) * v_; \
	if (code < b_) { range = b_; *q_ = (P)(v_ + ((2048 - v_) >> 5)); yes0; } else { range -= b_; code -= b_; *q_ = (P)(v_ - (v_ >> 5)); yes1; } } while (0)
/* the same with no branch on the bit, m = m << 1 | bit: encrypted data's bits can't be guessed, and each wrong guess costs a dozen cycles */
#define FLAT(p, m) do { P *q_ = (p); uint32_t v_ = *q_, b_, z_; NORM; b_ = (range >> 11) * v_; z_ = 0u - (uint32_t)(code < b_); \
	*q_ = (P)(v_ + (((2048 - v_) >> 5) & z_) - ((v_ >> 5) & ~z_)); range = (b_ & z_) | ((range - b_) & ~z_); code -= b_ & ~z_; m = (m << 1) + 1 + z_; } while (0)
#define TREE(p, bits, m) do { m = 1; for (int i_ = 0; i_ < (bits); i_++) BIT((p) + m, m <<= 1, m = m << 1 | 1); m -= 1u << (bits); } while (0)
#define LEN(p, l) do { P *t_ = (p); int k_ = 0; BIT(t_, , k_ = 1); if (!k_) TREE(t_ + 2 + ps * 8, 3, l); else { BIT(t_ + 1, , k_ = 2); \
	if (k_ == 1) { TREE(t_ + 130 + ps * 8, 3, l); l += 8; } else { TREE(t_ + 258, 8, l); l += 16; } } } while (0)

static void run(Z *z, uint32_t n) {
	uint32_t range = z->range, code = z->code, pos = z->pos, full = z->full; uint8_t *const dict = z->dict; const uint32_t size = z->size, stop = pos + n;
	const uint32_t pm = (1u << z->pb) - 1, lm = (1u << z->lp) - 1; int state = z->state; uint32_t r0 = z->r0, r1 = z->r1, r2 = z->r2, r3 = z->r3;
	while (pos < stop) {
		if (z->pending) {
			uint32_t k = z->pending < stop - pos ? z->pending : stop - pos, s = pos > r0 ? pos - r0 - 1 : pos + size - r0 - 1; z->pending -= k; full = size - full < k ? size : full + k;
			while (k--) { dict[pos++] = dict[s++]; if (s == size) s = 0; }
			continue;
		}
		if (z->short_in) break;
		const uint32_t ps = (uint32_t)(z->turn + pos) & pm; int rep = 0; uint32_t l;
		BIT(&z->is_match[(state << 4) + ps], goto literal, );
		BIT(&z->is_rep[state], , rep = 1);
		if (!rep) {
			uint32_t s; r3 = r2; r2 = r1; r1 = r0; LEN(z->len, l); state = state < 7 ? 7 : 10; { uint32_t c = l < 3 ? l : 3; TREE(z->slot + (c << 6), 6, s); }
			if (s < 4) r0 = s;
			else {
				uint32_t d = (s >> 1) - 1, m = 1; r0 = (2 | (s & 1)) << d;
				if (s < 14) { P *p = z->spec + (r0 - s); for (uint32_t i = 0; i < d; i++) BIT(p + m, m <<= 1, (m = m << 1 | 1, r0 += 1u << i)); }
				else {
					uint32_t v = 0; for (uint32_t i = d - 4; i; i--) { NORM; range >>= 1; if (code >= range) { code -= range; v = v << 1 | 1; } else v <<= 1; }
					r0 += v << 4; for (int i = 0; i < 4; i++) BIT(z->align + m, m <<= 1, (m = m << 1 | 1, r0 += 1u << i));
				}
				if (r0 == 0xffffffffu) { z->bad = 1; break; }   /* (an end mark: the size is always known here) */
			}
		} else {
			int k = 0; BIT(&z->g0[state], , k = 1);
			if (!k) {
				int one = 0; BIT(&z->long0[(state << 4) + ps], one = 1, );
				if (one) { if (r0 >= full) { z->bad = 1; break; } state = state < 7 ? 9 : 11; dict[pos] = dict[pos > r0 ? pos - r0 - 1 : pos + size - r0 - 1]; pos++; if (full < size) full++; continue; }
			} else { uint32_t d; BIT(&z->g1[state], , k = 2); if (k == 1) d = r1; else { BIT(&z->g2[state], , k = 3); if (k == 2) d = r2; else { d = r3; r3 = r2; } r2 = r1; } r1 = r0; r0 = d; }
			LEN(z->rlen, l); state = state < 7 ? 8 : 11;
		}
		if (r0 >= full) { z->bad = 1; break; }
		z->pending = l + 2; continue;
literal: {
			const uint32_t prev = full ? dict[pos ? pos - 1 : size - 1] : 0; P *const p = z->lit + (size_t)0x300 * ((((uint32_t)(z->turn + pos) & lm) << z->lc) + (prev >> (8 - z->lc))); uint32_t m = 1;
			if (state >= 7) {
				if (r0 >= full) { z->bad = 1; break; }
				uint32_t t = dict[pos > r0 ? pos - r0 - 1 : pos + size - r0 - 1], on = 0x100;   /* on: 0x100 while the bits agree with the match's */
				do { t <<= 1; const uint32_t b = t & on; FLAT(p + on + b + m, m); on &= ~(b ^ (0u - (m & 1))); } while (m < 0x100);
			}
			while (m < 0x100) FLAT(p + m, m);
			dict[pos++] = (uint8_t)m; if (full < size) full++; state = state < 4 ? 0 : state < 10 ? state - 3 : state - 6;
		}
	}
	z->range = range; z->code = code; z->pos = pos; z->full = full; z->state = state; z->r0 = r0; z->r1 = r1; z->r2 = r2; z->r3 = r3;
}

static void more(Z *z) {
	if (z->pos == z->size) { z->turn += z->pos; z->pos = z->from = 0; }
	uint32_t n = z->size - z->pos; if (n > 1 << 18) n = 1 << 18;
	if (!z->two) { if (n > z->left) n = (uint32_t)z->left; if (!n) { z->end = 1; return; } const uint32_t p = z->pos; run(z, n); z->left -= z->pos - p; if (z->pos == p) z->bad = 1; return; }
	if (!z->chunk) {
		const uint32_t c = next(z); if (z->short_in) { z->bad = 1; return; } if (!c) { z->end = 1; return; }
		if (c == 1 || c >= 0xe0) { z->turn = 0 - (uint64_t)z->pos; z->full = 0; } else if (c > 2 && c < 0x80) { z->bad = 1; return; }
		if (c < 0x80) { z->raw = 1; z->chunk = next(z) << 8; z->chunk = (z->chunk | next(z)) + 1; }
		else {
			z->raw = 0; z->chunk = (c & 31) << 16; z->chunk |= next(z) << 8; z->chunk = (z->chunk | next(z)) + 1; next(z); next(z);
			if (c >= 0xc0 && !props(z, next(z))) { z->bad = 1; return; } if (c >= 0xa0) fresh(z); if (!start(z)) { z->bad = 1; return; }
		}
	}
	if (n > z->chunk) n = z->chunk;
	const uint32_t p = z->pos;
	if (z->raw) { while (n-- && !z->short_in) { const uint8_t b = (uint8_t)next(z); if (z->short_in) break; z->dict[z->pos++] = b; if (z->full < z->size) z->full++; } }
	else { run(z, n); if (z->pos - p == z->chunk && z->range < 1u << 24) { z->range <<= 8; z->code = z->code << 8 | next(z); } }
	z->chunk -= z->pos - p; if (z->pos == p) z->bad = 1;
}

JNIEXPORT void JNICALL Java_org_projectnativ_app_LzmaFast_close0(JNIEnv *e, jclass c, jlong h) { (void)e; (void)c; Z *z = (Z *)(intptr_t)h; if (z) { free(z->dict); free(z); } }
JNIEXPORT jlong JNICALL Java_org_projectnativ_app_LzmaFast_open0(JNIEnv *e, jclass c, jint fd, jlong at, jlong packed, jboolean two, jbyteArray pr, jlong size) {
	(void)c; jbyte p[5] = {0}; const jsize n = (*e)->GetArrayLength(e, pr); if (n != (two ? 1 : 5)) return 0; (*e)->GetByteArrayRegion(e, pr, 0, n, p); uint64_t d;
	if (two) { const unsigned b = (uint8_t)p[0]; if (b > 40) return 0; d = b == 40 ? 0xffffffffu : (uint64_t)(2 | (b & 1)) << (b / 2 + 11); } else d = (uint8_t)p[1] | (uint32_t)(uint8_t)p[2] << 8 | (uint32_t)(uint8_t)p[3] << 16 | (uint64_t)(uint8_t)p[4] << 24;
	if (size >= 0 && d > (uint64_t)size) d = (uint64_t)size; if (d < 4096) d = 4096; if (d > 256u << 20) return 0;
	Z *z = calloc(1, sizeof *z); if (!z) return 0; z->dict = malloc(d); z->size = (uint32_t)d; z->fd = fd; z->at = at; z->packed = packed; z->two = two; z->left = size;
	if (!z->dict || (!two && !props(z, (uint8_t)p[0]))) { free(z->dict); free(z); return 0; }
	if (!two) { fresh(z); if (!start(z)) z->bad = 1; }
	return (jlong)(intptr_t)z;
}
/* bytes read, -1 at the end, -2 damaged */
JNIEXPORT jint JNICALL Java_org_projectnativ_app_LzmaFast_read0(JNIEnv *e, jclass c, jlong h, jbyteArray b, jint off, jint n) {
	(void)c; Z *z = (Z *)(intptr_t)h; while (z->from == z->pos) { if (z->bad) return -2; if (z->end) return -1; more(z); }
	if ((uint32_t)n > z->pos - z->from) n = (jint)(z->pos - z->from);
	(*e)->SetByteArrayRegion(e, b, off, n, (const jbyte *)z->dict + z->from); z->from += (uint32_t)n; return n;
}
