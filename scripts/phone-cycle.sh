#!/data/data/com.termux/files/usr/bin/bash
# Run in Termux. Regenerates the Round 4 code with ReXGlue v0.10.0 inside proot Ubuntu
# using config/r4_extra_functions.txt, then pushes it to the private r4-build branch,
# which starts the cloud build. The game files never leave the phone; only the generated code does,
# to your own PRIVATE repo.
set -e
REPO=~/r4push
ROOTFS=$PREFIX/var/lib/proot-distro/containers/ubuntu/rootfs
PROJ=$ROOTFS/root/r4/v10/proj
cd "$REPO"
git fetch -q origin main
git checkout -q r4-build 2>/dev/null || true
git pull -q --no-edit --no-rebase origin r4-build
git checkout -q origin/main -- config android scripts patches project .github
# Rebuild the manifest: keep everything above [entrypoint.functions], then list the addresses.
sed -i '/^\[entrypoint.functions\]/,$d' "$PROJ/fnc_manifest.toml"
{
  echo "[entrypoint.functions]"
  # r4_scanned_functions.txt is optional and local (written by scripts/r4-scan.sh); duplicates are dropped.
  cat config/r4_extra_functions.txt config/r4_scanned_functions.txt 2>/dev/null | grep -E '^0x[0-9A-Fa-f]+' | awk '{a=toupper(substr($1,3)); if (!(a in seen)) {seen[a]=1; print "0x" a " = { name = \"sub_" a "\" }"}}'
} >> "$PROJ/fnc_manifest.toml"
tail -5 "$PROJ/fnc_manifest.toml"
echo "== codegen (about 9 minutes, keep the screen on) =="
proot-distro login ubuntu -- bash -c 'cd ~/r4/v10/proj && ../sdk/linux-arm64/bin/rexglue codegen --ignore-stamp > /root/cg.log 2>&1; rc=$?; echo EXIT=$rc; grep -v "^  phase" /root/cg.log | tail -12; exit $rc'
rm -rf r4-generated
cp -r "$PROJ/generated/default" r4-generated
rm -f r4-generated/codegen.*.json
# Re-apply our hand fixes (debug-network guard + logging) that regeneration removes.
if [ -f r4-patches/r4-generated-guard.patch ]; then git apply --whitespace=nowarn r4-patches/r4-generated-guard.patch && echo "guard patch applied"; fi
git config user.name "xav12k"; git config user.email "xav12k@users.noreply.github.com"
git add -A r4-generated
git commit -qm "Round 4 generated code (functions: $(cat config/r4_extra_functions.txt config/r4_scanned_functions.txt 2>/dev/null | grep -cE '^0x'))" || echo "nothing changed"
git push origin r4-build
echo "DONE: the cloud build has started"
