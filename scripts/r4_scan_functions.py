#!/usr/bin/env python3
"""Find function entry points that ReXGlue codegen missed in Fight Night Round 4's default.xex.

Why: codegen finds functions by following direct calls. Functions that are only reached through
function pointers or vtables are missed, and the game then aborts at run time with
"Call to invalid or unregistered function at guest address 0x...", one address per test run.

What this does (all on the phone, the game file never leaves it):
  1. Decodes default.xex to its PE image (decrypt + decompress, same steps as the SDK's loader).
  2. Collects every address that looks like a function pointer: 4-byte words in the data
     sections (vtables, callback tables, .pdata) and lis/addi address pairs in the code.
  3. Drops the ones codegen already has (read from the generated sources) and the ones that are
     jump targets inside an existing function, and keeps those that start right after a
     return/branch/padding and begin with a valid PowerPC instruction.
  4. Writes the survivors, one address per line, to the output file (addresses only).

Needs: python3, the openssl command line tool and the compiled scripts/xexdecode.c helper
(scripts/r4-scan.sh builds it).
"""
import argparse
import bisect
import glob
import os
import re
import struct
import subprocess
import sys
import tempfile
from array import array

MASTER_KEYS = [
    ("retail", bytes.fromhex("20B185A59D28FDC340583FBB0896BF91")),
    ("devkit", bytes(16)),
    ("retail-xex1", bytes.fromhex("A26C10F71FD935E98B99922CE9321572")),
    ("devkit-xex1", bytes.fromhex("A8B00512EDE3638DC658B3101F9F50D1")),
]
FORMAT_INFO_KEY = 0x000003FF
PAGE_4K = 0x10000000
MZ = b"\x4d\x5a\x90\x00"

# Primary opcodes a real PowerPC instruction can start with.
VALID_PRIMARY = {4, 7, 8, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 23, 24, 25, 26, 27, 28,
                 29, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49,
                 50, 51, 52, 53, 54, 55, 58, 59, 62, 63}


def die(msg):
    print("ERROR: " + msg, file=sys.stderr)
    sys.exit(1)


def aes_cbc_decrypt(key, data):
    data = data[: len(data) & ~15]
    if not data:
        return b""
    r = subprocess.run(["openssl", "enc", "-d", "-aes-128-cbc", "-nopad", "-K", key.hex(),
                        "-iv", "00" * 16], input=data, capture_output=True)
    if r.returncode != 0:
        die("openssl failed: " + r.stderr.decode(errors="replace")[:200])
    return r.stdout


def decode_xex(path, helper):
    d = open(path, "rb").read()
    if d[:4] != b"XEX2":
        die("%s is not an XEX2 file" % path)
    flags, hsize, _res, sec, count = struct.unpack(">IIIII", d[4:24])
    opt = {}
    for i in range(count):
        k, v = struct.unpack(">II", d[0x18 + 8 * i: 0x20 + 8 * i])
        opt[k] = v
    if FORMAT_INFO_KEY not in opt:
        die("XEX has no file format header")
    # Security info (XEX2): image_flags +0x10C, aes_key +0x150, page descriptors +0x184.
    image_flags, = struct.unpack(">I", d[sec + 0x10C: sec + 0x110])
    enc_key = d[sec + 0x150: sec + 0x160]
    npages, = struct.unpack(">I", d[sec + 0x180: sec + 0x184])
    page_size = 0x1000 if image_flags & PAGE_4K else 0x10000
    total_pages = 0
    for i in range(npages):
        v, = struct.unpack(">I", d[sec + 0x184 + 0x18 * i: sec + 0x188 + 0x18 * i])
        total_pages += v >> 4
    image_size = total_pages * page_size
    f = opt[FORMAT_INFO_KEY]
    info_size, enc, comp = struct.unpack(">IHH", d[f: f + 8])
    data = d[hsize:]
    print("xex: header %d bytes, image %d bytes, encryption %d, compression %d" %
          (hsize, image_size, enc, comp))
    if enc not in (0, 1):
        die("unknown XEX encryption type %d" % enc)
    if comp not in (0, 1, 2):
        die("unsupported XEX compression type %d" % comp)

    for name, master in MASTER_KEYS:
        if enc == 1:
            session = aes_cbc_decrypt(master, enc_key)
            plain = aes_cbc_decrypt(session, data)
        else:
            plain = data
        if comp == 0:
            image = plain[:image_size]
        elif comp == 1:
            image = bytearray(image_size)
            nblocks = (info_size - 8) // 8
            pin = pout = 0
            for n in range(nblocks):
                dsz, zsz = struct.unpack(">II", d[f + 8 + 8 * n: f + 16 + 8 * n])
                image[pout: pout + dsz] = plain[pin: pin + dsz]
                pin += dsz
                pout += dsz + zsz
            image = bytes(image)
        else:
            window, = struct.unpack(">I", d[f + 8: f + 12])
            block_size, = struct.unpack(">I", d[f + 12: f + 16])
            comp_stream = bytearray()
            off = 0
            while block_size:
                if block_size < 24 or off + block_size > len(plain):
                    break  # wrong key (garbage) or damaged data
                block = plain[off: off + block_size]
                nxt, = struct.unpack(">I", block[:4])
                p = 24
                while p + 2 <= len(block):
                    chunk = (block[p] << 8) | block[p + 1]
                    p += 2
                    if chunk == 0 or p + chunk > len(block):
                        break
                    comp_stream += block[p: p + chunk]
                    p += chunk
                off += block_size
                block_size = nxt
            if not comp_stream:
                continue
            with tempfile.TemporaryDirectory() as td:
                fin, fout = os.path.join(td, "in"), os.path.join(td, "out")
                open(fin, "wb").write(comp_stream)
                r = subprocess.run([helper, fin, fout, str(window), str(image_size)],
                                   capture_output=True)
                if r.returncode != 0:
                    continue  # wrong key gives garbage that fails to decompress
                image = open(fout, "rb").read()
        if image[:4] == MZ:
            print("xex: decoded with the %s key" % name)
            return image
    die("could not decode the XEX image (no known key produced a PE image)")


def parse_pe(img):
    """PowerPC PE as stored in an XEX. Byte order is detected from the header. Returns (base, sections)."""
    e = None
    for fmt in (">I", "<I"):
        v, = struct.unpack(fmt, img[0x3C:0x40])
        if v < len(img) - 4 and img[v: v + 4] == b"PE\0\0":
            e = v
            break
    if e is None:
        e = img.find(b"PE\0\0", 0, 0x2000)
    if e < 0:
        print("first 128 bytes of the image: " + img[:128].hex())
        die("decoded image has no PE header")
    E = ">" if img[e + 4: e + 6] == b"\x01\xf2" else "<"
    print("pe: header at 0x%X, machine bytes %s, %s-endian fields" %
          (e, img[e + 4: e + 6].hex(), "big" if E == ">" else "little"))
    nsec, = struct.unpack(E + "H", img[e + 6: e + 8])
    optsz, = struct.unpack(E + "H", img[e + 20: e + 22])
    opt = e + 24
    base, = struct.unpack(E + "I", img[opt + 28: opt + 32])
    secs = []
    sp = opt + optsz
    for i in range(nsec):
        h = img[sp + 40 * i: sp + 40 * i + 40]
        name = h[:8].rstrip(b"\0").decode("latin1")
        vsize, va, rsize, raw, _, _, _, _, chars = struct.unpack(E + "IIIIIIHHI", h[8:40])
        size = max(vsize, rsize) if vsize == 0 else vsize
        if raw == va or raw == 0:
            blob = img[va: va + size]
        else:
            blob = img[raw: raw + min(rsize, size)]
            blob += bytes(size - len(blob))
        secs.append({"name": name, "va": base + va, "size": size, "data": blob,
                     "exec": bool(chars & 0x20000000 or chars & 0x20)})
    return base, secs


def words_of(blob):
    n = len(blob) // 4
    a = array("I")
    a.frombytes(blob[: n * 4])
    if sys.byteorder == "little":
        a.byteswap()
    return a


def load_known(gen_dir):
    """Function starts, loc_ labels and function extents from the generated sources."""
    funcs = {}
    labels = set()
    start_re = re.compile(r"^DEFINE_REX_FUNC\(sub_([0-9A-F]{8})\)")
    files = glob.glob(os.path.join(gen_dir, "*_recomp.*.cpp")) or \
        glob.glob(os.path.join(gen_dir, "*.cpp"))
    if not files:
        die("no generated sources found in " + gen_dir)
    for fn in files:
        cur = None
        ninstr = 0
        for line in open(fn, errors="replace"):
            m = start_re.match(line)
            if m:
                cur = int(m.group(1), 16)
                funcs[cur] = cur
                ninstr = 0
                continue
            if cur is not None and line.startswith("\t// "):
                ninstr += 1
                if cur + 4 * ninstr - 4 > funcs[cur]:
                    funcs[cur] = cur + 4 * ninstr - 4
                continue
            if cur is not None and line.startswith("loc_"):
                a = int(line[4:12], 16)
                labels.add(a)
                if a > funcs[cur]:
                    funcs[cur] = a
    # Extra registered entries (fnc_init.cpp lists every function that was registered).
    for fn in glob.glob(os.path.join(gen_dir, "*_init.cpp")):
        for m in re.finditer(r"\{\s*0x([0-9A-Fa-f]{8}),\s*sub_", open(fn, errors="replace").read()):
            funcs.setdefault(int(m.group(1), 16), int(m.group(1), 16))
    return funcs, labels


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--xex", required=True)
    ap.add_argument("--generated", required=True, help="directory with the generated .cpp files")
    ap.add_argument("--helper", required=True, help="compiled scripts/xexdecode.c")
    ap.add_argument("--out", required=True)
    ap.add_argument("--dump-image", help="also keep the decoded PE image at this path")
    ap.add_argument("--max", type=int, default=4000, help="stop if more candidates than this")
    args = ap.parse_args()

    img = decode_xex(args.xex, args.helper)
    if args.dump_image:
        open(args.dump_image, "wb").write(img)
    base, secs = parse_pe(img)
    code = [s for s in secs if s["exec"]]
    if not code:
        die("no executable section found")
    lo = min(s["va"] for s in code)
    hi = max(s["va"] + s["size"] for s in code)
    print("pe: base 0x%08X, code 0x%08X-0x%08X, sections: %s" %
          (base, lo, hi, ", ".join(s["name"] for s in secs)))

    funcs, labels = load_known(args.generated)
    starts = sorted(funcs)
    print("generated: %d functions, %d labels" % (len(starts), len(labels)))
    if len(starts) < 1000:
        die("too few functions in the generated code; point --generated at the codegen output")

    # Words of the code, indexed by (address - lo) / 4, for the predecessor / opcode checks.
    cw = {}
    for s in code:
        cw[s["va"]] = words_of(s["data"])

    def word_at(a):
        for sva, w in cw.items():
            if sva <= a < sva + 4 * len(w):
                return w[(a - sva) >> 2]
        return None

    def interior(a):
        i = bisect.bisect_left(starts, a) - 1
        for j in range(i, max(i - 6, -1), -1):
            if funcs[starts[j]] >= a:
                return True
            if starts[j] < a - 0x20000:
                break
        return False

    def plausible(a):
        if a & 3 or not (lo <= a < hi):
            return False
        if a in funcs or a in labels:
            return False
        w, prev, nxt = word_at(a), word_at(a - 4), word_at(a + 4)
        if w is None or w == 0 or prev is None:
            return False
        if (w >> 26) not in VALID_PRIMARY:
            return False
        ends = (prev == 0x4E800020 or prev == 0x4E800420 or prev == 0 or prev == 0x60000000 or
                (prev & 0xFC000003) in (0x48000000, 0x48000002))
        if not ends:
            return False
        if interior(a):
            return False
        return True

    found = {}  # address -> source

    def add(a, src):
        if a not in found and plausible(a):
            found[a] = src

    # 1) function pointers stored in data (vtables, callback tables, .pdata)
    for s in secs:
        if s["exec"]:
            continue
        w = words_of(s["data"])
        for i, v in enumerate(w):
            if lo <= v < hi and not (v & 3):
                add(v, "data:" + s["name"])

    # 2) lis rD,hi ; addi rD,rD,lo (or ori) pairs in the code that build a code address
    for sva, w in cw.items():
        n = len(w)
        for i in range(n):
            x = w[i]
            if (x >> 26) != 15 or ((x >> 16) & 31) != 0:  # lis = addis rD,0,imm
                continue
            rd = (x >> 21) & 31
            hi16 = (x & 0xFFFF)
            for j in range(i + 1, min(i + 9, n)):
                y = w[j]
                op = y >> 26
                if op in (14, 24) and ((y >> 16) & 31) == rd:  # addi / ori with rA = rD
                    lo16 = y & 0xFFFF
                    if op == 14 and lo16 & 0x8000:
                        lo16 -= 0x10000
                    a = ((hi16 << 16) + lo16) & 0xFFFFFFFF
                    add(a, "lis")
                    break
                if ((y >> 21) & 31) == rd and op in (14, 15, 31, 32, 34, 36, 38):
                    break  # rD overwritten by something else

    by_src = {}
    for a, src in found.items():
        by_src[src] = by_src.get(src, 0) + 1
    print("candidates: %d  %s" % (len(found), dict(sorted(by_src.items()))))
    if len(found) > args.max:
        die("%d candidates is more than --max %d; the heuristics are off, not writing anything" %
            (len(found), args.max))
    with open(args.out, "w") as f:
        f.write("# Function entry points found by scripts/r4_scan_functions.py (addresses only).\n")
        for a in sorted(found):
            f.write("0x%08X  # %s\n" % (a, found[a]))
    print("wrote %s" % args.out)
    for a in sorted(found)[:30]:
        print("  0x%08X  %s" % (a, found[a]))
    if len(found) > 30:
        print("  ... and %d more" % (len(found) - 30))


if __name__ == "__main__":
    main()
