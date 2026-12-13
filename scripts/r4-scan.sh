#!/data/data/com.termux/files/usr/bin/bash
# Run in Termux. Finds the function entry points that codegen misses (the cause of the
# "Call to invalid or unregistered function" crashes) by scanning your own default.xex on the phone,
# then runs the normal regenerate-and-build cycle with all of them at once.
# The game file never leaves the phone; only addresses are written, to config/r4_scanned_functions.txt
# (a local file that is not committed). Use --scan-only to stop after the scan.
# To undo: rm ~/r4push/config/r4_scanned_functions.txt
set -e
REPO=~/r4push
ROOTFS=$PREFIX/var/lib/proot-distro/containers/ubuntu/rootfs
PROJ=$ROOTFS/root/r4/v10/proj
XEX=$PROJ/assets/default.xex
WORK=~/r4scan
cd "$REPO"
[ -f "$XEX" ] || { echo "default.xex not found at $XEX"; exit 1; }

for t in python3:python clang:clang openssl:openssl-tool git:git; do
  command -v "${t%%:*}" >/dev/null 2>&1 || { echo "installing ${t##*:}"; pkg install -y "${t##*:}"; }
done

mkdir -p "$WORK"
if [ ! -d "$WORK/libmspack/.git" ]; then
  git clone -q --depth 1 https://github.com/kyz/libmspack.git "$WORK/libmspack"
fi
M="$WORK/libmspack/libmspack/mspack"
clang -O2 -I"$M" scripts/xexdecode.c "$M/lzxd.c" "$M/system.c" -o "$WORK/xexdecode"

GEN="$PROJ/generated/default"
ls "$GEN"/*_recomp.*.cpp >/dev/null 2>&1 || GEN="$REPO/r4-generated"
ls "$GEN"/*_recomp.*.cpp >/dev/null 2>&1 || { echo "no generated code found; run scripts/phone-cycle.sh once first"; exit 1; }
echo "== scanning $XEX against $GEN =="
python3 scripts/r4_scan_functions.py --xex "$XEX" --generated "$GEN" --helper "$WORK/xexdecode" \
  --out config/r4_scanned_functions.txt

[ "$1" = "--scan-only" ] && { echo "Scan done. Now run: bash scripts/phone-cycle.sh"; exit 0; }
bash scripts/phone-cycle.sh || {
  echo "The cycle failed. If codegen complained about an address, remove the scan and retry:"
  echo "  rm ~/r4push/config/r4_scanned_functions.txt && bash scripts/phone-cycle.sh"
  exit 1
}
