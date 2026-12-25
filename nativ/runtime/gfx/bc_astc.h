/* BC1/2/3 blocks rewritten as ASTC 4x4 ones, for the GPUs that read ASTC and not BC (Mali, Adreno's older ones, PowerVR). Decoding them to
 * RGBA8 instead made every texel read 4x the bytes: Spelunky's cave spent 40% of a Mali-G52's frame on it (10.3 of 10.3 Mcycles a frame
 * with its textures, 6.2 with a 1x1 one in their place). A block keeps its own two endpoints and indices, so no search is needed:
 *   alpha constant    2-bit weights (0, 1/3, 2/3, 1: BC's own), endpoints at 8 bits: exact to the rounding
 *   colour constant   3-bit weights on the alpha, 8-bit endpoints: the same
 *   both vary         a weight plane each, 2 bits: endpoints in 48 levels (within 3/255) and alpha in 4 steps of the block's range
 *   BC1's 3 colours   3 weights (0, 1/2, 1); with a transparent texel the block can't be said here: bc_astc_ok says no, the caller decodes
 * Checked against another decoder by tests/bc_astc_test.py. */
#ifndef BC_ASTC_H
#define BC_ASTC_H
#include <stdint.h>
#include <string.h>
static uint8_t bca_trit[243], bca_q48[256], bca_u48[48]; static int bca_ready;
static void bca_init(void) {
	memset(bca_trit, 255, sizeof bca_trit);
	for (int T = 0; T < 256; T++) {   /* the smallest byte that decodes to each five trits (a short group's missing bits are then 0) */
		int C, t0, t1, t2, t3, t4;
		if (((T >> 2) & 7) == 7) { C = ((T >> 5) << 2) | (T & 3); t4 = t3 = 2; }
		else { C = T & 31; if (((T >> 5) & 3) == 3) { t4 = 2; t3 = T >> 7; } else { t4 = T >> 7; t3 = (T >> 5) & 3; } }
		if ((C & 3) == 3) { t2 = 2; t1 = C >> 4; t0 = ((C >> 3) & 1) << 1 | (((C >> 2) & 1) & ~((C >> 3) & 1)); }
		else if (((C >> 2) & 3) == 3) { t2 = t1 = 2; t0 = C & 3; }
		else { t2 = C >> 4; t1 = (C >> 2) & 3; t0 = ((C >> 1) & 1) << 1 | ((C & 1) & ~((C >> 1) & 1)); }
		int k = t0 + 3 * t1 + 9 * t2 + 27 * t3 + 81 * t4; if (k < 243 && bca_trit[k] == 255 && !(k && !T)) bca_trit[k] = (uint8_t)T;
	}
	for (int v = 0; v < 48; v++) {
		int a = v & 1, b = (v >> 1) & 1, c = (v >> 2) & 1, d = (v >> 3) & 1, A = a ? 511 : 0, B = d << 8 | c << 7 | b << 6 | d << 2 | c << 1 | b;
		int t = ((v >> 4) * 22 + B) ^ A; bca_u48[v] = (uint8_t)((A & 0x80) | (t >> 2));
	}
	for (int x = 0; x < 256; x++) { int best = 999; for (int v = 0; v < 48; v++) { int e = x > bca_u48[v] ? x - bca_u48[v] : bca_u48[v] - x; if (e < best) { best = e; bca_q48[x] = (uint8_t)v; } } }
	bca_ready = 1;
}
typedef struct { uint64_t w[2]; int n; } BcaBits;
static inline void bca_put(BcaBits *b, uint64_t v, int n) {
	int k = b->n & 63, i = b->n >> 6; b->w[i] |= v << k; if (k + n > 64) b->w[i + 1] |= v >> (64 - k); b->n += n;
}
static void bca_trits(BcaBits *b, const uint8_t *v, int n, int m) {   /* n values of m bits and a trit each */
	static const uint8_t tb[5] = { 2, 2, 1, 2, 1 };
	for (int i = 0; i < n; i += 5) {
		const int c = n - i < 5 ? n - i : 5; int k = 0; for (int j = c - 1; j >= 0; j--) k = 3 * k + (v[i + j] >> m);
		int T = bca_trit[k];
		for (int j = 0; j < c; j++) { bca_put(b, v[i + j] & ((1u << m) - 1), m); bca_put(b, T & ((1 << tb[j]) - 1), tb[j]); T >>= tb[j]; }
	}
}
static inline uint64_t bca_rev(uint64_t x) {
	x = (x >> 1 & 0x5555555555555555ull) | (x & 0x5555555555555555ull) << 1; x = (x >> 2 & 0x3333333333333333ull) | (x & 0x3333333333333333ull) << 2;
	x = (x >> 4 & 0x0f0f0f0f0f0f0f0full) | (x & 0x0f0f0f0f0f0f0f0full) << 4; return __builtin_bswap64(x);
}
static void bca_end(BcaBits *b, const BcaBits *w, uint8_t out[16]) { b->w[0] |= bca_rev(w->w[1]); b->w[1] |= bca_rev(w->w[0]); memcpy(out, b->w, 16); }   /* the weights from the top down */
static inline void bca_565(uint32_t c, uint8_t o[3]) { uint32_t r = c >> 11, g = (c >> 5) & 63, b = c & 31; o[0] = (uint8_t)(r << 3 | r >> 2); o[1] = (uint8_t)(g << 2 | g >> 4); o[2] = (uint8_t)(b << 3 | b >> 2); }

/* whether these BC1 blocks can all be said in ASTC here: none has a transparent texel */
static int bc_astc_ok(const uint8_t *p, size_t nblocks) {
	for (size_t b = 0; b < nblocks; b++, p += 8) {
		uint16_t c0, c1; uint32_t i; memcpy(&c0, p, 2); memcpy(&c1, p + 2, 2); memcpy(&i, p + 4, 4);
		if (c0 <= c1 && (i & (i >> 1) & 0x55555555u)) return 0;
	}
	return 1;
}
/* one block: kind 1, 2, 3 for BC1 (8 bytes in), BC2, BC3 (16); 16 bytes out */
static void bc_astc_block(const uint8_t *in, int kind, uint8_t out[16]) {
	const uint8_t *cb = kind == 1 ? in : in + 8; uint16_t c0, c1; uint32_t idx; memcpy(&c0, cb, 2); memcpy(&c1, cb + 2, 2); memcpy(&idx, cb + 4, 4);
	uint8_t e[2][3]; bca_565(c0, e[0]); bca_565(c1, e[1]);
	uint8_t al[16], amin = 255, amax = 255; BcaBits b = { { 0, 0 }, 0 }, w = { { 0, 0 }, 0 };
	int three = kind == 1 && c0 <= c1;
	int swap = e[1][0] + e[1][1] + e[1][2] < e[0][0] + e[0][1] + e[0][2];   /* (the decoder turns a pair in the other order into blue-contracted colours) */
	if (kind == 2) { uint64_t a; memcpy(&a, in, 8); amin = 255; amax = 0; for (int i = 0; i < 16; i++) { al[i] = (uint8_t)(17 * ((a >> (4 * i)) & 15)); if (al[i] < amin) amin = al[i]; if (al[i] > amax) amax = al[i]; } }
	else if (kind == 3) {
		uint64_t a; memcpy(&a, in, 8); const int a0 = in[0], a1 = in[1]; a >>= 16;
		if (a0 == a1 && (a0 == 255 || !a)) { amin = amax = (uint8_t)a0; if (a0 == 255) { for (int i = 0; i < 16; i++) if (((a >> (3 * i)) & 7) == 6) amin = 0; for (int i = 0; amin == 0 && i < 16; i++) al[i] = ((a >> (3 * i)) & 7) == 6 ? 0 : 255; } }
		else {
			uint8_t t[8] = { (uint8_t)a0, (uint8_t)a1 };
			if (a0 > a1) for (int s = 2; s < 8; s++) t[s] = (uint8_t)(((8 - s) * a0 + (s - 1) * a1 + 3) / 7);
			else { for (int s = 2; s < 6; s++) t[s] = (uint8_t)(((6 - s) * a0 + (s - 1) * a1 + 2) / 5); t[6] = 0; t[7] = 255; }
			amin = 255; amax = 0; for (int i = 0; i < 16; i++) { al[i] = t[(a >> (3 * i)) & 7]; if (al[i] < amin) amin = al[i]; if (al[i] > amax) amax = al[i]; }
		}
	}
	if (amin == amax) {   /* the colour alone varies */
		bca_put(&b, three ? 0x51 : 0x42, 11); bca_put(&b, 0, 2); bca_put(&b, amin == 255 ? 8 : 12, 4);
		for (int k = 0; k < 3; k++) { bca_put(&b, e[swap][k], 8); bca_put(&b, e[!swap][k], 8); }
		if (amin != 255) { bca_put(&b, amin, 8); bca_put(&b, amin, 8); }
		if (three) {
			static const uint8_t m[4] = { 0, 2, 1, 1 }; uint8_t v[16];
			for (int i = 0; i < 16; i++) { v[i] = m[(idx >> (2 * i)) & 3]; if (swap) v[i] = (uint8_t)(2 - v[i]); }
			bca_trits(&w, v, 16, 0);
		} else {   /* BC's 0, 1, 2, 3 are the weights 0, 3, 1, 2, and from the other end those weights' complement */
			const uint32_t lo = idx & 0x55555555u, hi = (idx >> 1) & 0x55555555u; uint32_t v = lo << 1 | (lo ^ hi);
			if (swap) v = ~v;
			w.w[0] = v;
		}
		bca_end(&b, &w, out); return;
	}
	const uint32_t same = idx ^ ((idx & 3) * 0x55555555u);
	if (c0 == c1 || !same) {   /* the alpha alone varies */
		uint8_t c[3]; const int s = idx & 3; if (kind == 3 && in[0] > in[1]) { amax = in[0]; amin = in[1]; }   /* (BC3's own eight steps) */
		const uint32_t rng = amax - amin;
		for (int k = 0; k < 3; k++) c[k] = c0 == c1 || s == 0 ? e[0][k] : s == 1 ? e[1][k] : (uint8_t)((s == 2 ? 2 * e[0][k] + e[1][k] + 1 : e[0][k] + 2 * e[1][k] + 1) / 3);
		bca_put(&b, 0x53, 11); bca_put(&b, 0, 2); bca_put(&b, 10, 4);   /* (RGB, its scale, and two alphas) */
		for (int k = 0; k < 3; k++) bca_put(&b, c[k], 8);
		bca_put(&b, 255, 8); bca_put(&b, amin, 8); bca_put(&b, amax, 8);
		for (int i = 0; i < 16; i++) w.w[0] |= (uint64_t)((7 * (uint32_t)(al[i] - amin) + rng / 2) / rng) << (3 * i);
		bca_end(&b, &w, out); return;
	}
	uint8_t q[8]; int s0 = 0, s1 = 0;
	for (int k = 0; k < 3; k++) { q[2 * k] = bca_q48[e[swap][k]]; q[2 * k + 1] = bca_q48[e[!swap][k]]; s0 += bca_u48[q[2 * k]]; s1 += bca_u48[q[2 * k + 1]]; }
	if (s1 < s0) { swap = !swap; for (int k = 0; k < 3; k++) { uint8_t t = q[2 * k]; q[2 * k] = q[2 * k + 1]; q[2 * k + 1] = t; } }   /* (the rounding turned them round) */
	q[6] = bca_q48[amin]; q[7] = bca_q48[amax];
	bca_put(&b, 0x442, 11); bca_put(&b, 0, 2); bca_put(&b, 12, 4); bca_trits(&b, q, 8, 4);
	b.w[0] |= (uint64_t)3 << 62;   /* the second plane is the alpha's: under the 64 bits of weights */
	const int qa0 = bca_u48[q[6]], qr = bca_u48[q[7]] - qa0;
	const uint32_t lo = idx & 0x55555555u, hi = (idx >> 1) & 0x55555555u; uint32_t v = lo << 1 | (lo ^ hi); if (swap) v = ~v;
	for (int i = 0; i < 16; i++) {
		int a = qr > 0 ? (3 * (al[i] - qa0) + qr / 2) / qr : 0; a = al[i] < qa0 || a < 0 ? 0 : a > 3 ? 3 : a;
		w.w[0] |= (uint64_t)(((v >> (2 * i)) & 3) | (uint32_t)a << 2) << (4 * i);
	}
	bca_end(&b, &w, out);
}
static void bc_astc(const uint8_t *in, int kind, size_t nblocks, uint8_t *out) {
	const size_t bsz = kind == 1 ? 8 : 16; if (!bca_ready) bca_init();
	for (size_t i = 0; i < nblocks; i++) bc_astc_block(in + bsz * i, kind, out + 16 * i);
}
#endif
