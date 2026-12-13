// Tiny LZX helper for scripts/r4_scan_functions.py. Build against libmspack (LGPL, fetched by r4-scan.sh):
//   xexdecode <compressed-in> <image-out> <window_size> <image_size>
// It runs the same libmspack call the ReXGlue SDK uses to unpack the "normal" (LZX) XEX image.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/types.h>
#include "mspack.h"
#include "lzx.h"

typedef struct { unsigned char *buf; off_t size, off; } MF;
static int rd(struct mspack_file *h, void *b, int n) {
  MF *f = (MF *)h; off_t t = f->size - f->off; if (n < t) t = n;
  memcpy(b, f->buf + f->off, (size_t)t); f->off += t; return (int)t;
}
static int wr(struct mspack_file *h, void *b, int n) {
  MF *f = (MF *)h; off_t t = f->size - f->off; if (n < t) t = n;
  memcpy(f->buf + f->off, b, (size_t)t); f->off += t; return (int)t;
}
static void *al(struct mspack_system *s, size_t n) { (void)s; return calloc(n, 1); }
static void fr(void *p) { free(p); }
static void cp(void *s, void *d, size_t n) { memcpy(d, s, n); }

static unsigned char *slurp(const char *p, long *n) {
  FILE *f = fopen(p, "rb"); if (!f) return NULL;
  fseek(f, 0, SEEK_END); *n = ftell(f); fseek(f, 0, SEEK_SET);
  unsigned char *b = malloc(*n ? *n : 1);
  if (fread(b, 1, *n, f) != (size_t)*n) { fclose(f); return NULL; }
  fclose(f); return b;
}

int main(int argc, char **argv) {
  if (argc != 5) { fprintf(stderr, "usage: %s in out window_size image_size\n", argv[0]); return 2; }
  long in_n; unsigned char *in = slurp(argv[1], &in_n);
  if (!in) { fprintf(stderr, "cannot read %s\n", argv[1]); return 2; }
  unsigned long window = strtoul(argv[3], 0, 0), out_n = strtoul(argv[4], 0, 0);
  int bits = 0; while ((1ul << bits) < window) bits++;
  if ((1ul << bits) != window) { fprintf(stderr, "window size is not a power of two\n"); return 2; }
  unsigned char *out = calloc(out_n, 1);
  MF src = { in, in_n, 0 }, dst = { out, (off_t)out_n, 0 };
  struct mspack_system sys; memset(&sys, 0, sizeof sys);
  sys.read = rd; sys.write = wr; sys.alloc = al; sys.free = fr; sys.copy = cp;
  struct lzxd_stream *l = lzxd_init(&sys, (struct mspack_file *)&src, (struct mspack_file *)&dst,
                                    bits, 0, 0x8000, (off_t)out_n, 0);
  if (!l) { fprintf(stderr, "lzxd_init failed\n"); return 3; }
  int rc = lzxd_decompress(l, (off_t)out_n);
  lzxd_free(l);
  if (rc) { fprintf(stderr, "LZX error %d\n", rc); return 4; }
  FILE *o = fopen(argv[2], "wb"); fwrite(out, 1, out_n, o); fclose(o);
  return 0;
}
