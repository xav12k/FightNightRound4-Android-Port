# Contributing

Thanks for helping out. A few ground rules:

- **Never share game files.** Do not attach, upload or link disc images, game
  files, recompiled code (`build/generated`), built executables or memory
  dumps of the game. Issues and pull requests containing them will be removed.
- **Code in this repository must be original.** Hooks may refer to game
  functions by address, but must not contain copied or recompiled game code.

## Reporting bugs

Include where in the game it happens, what you expected, and your device, GPU
and GPU driver. Attach `FNCReborn/FNCReborn.log` from the device's storage. A
screenshot you took yourself is fine. Problems with the Windows version belong
in [FNC Reborn](https://github.com/whompay/FNCReborn).

## Making changes

- Game-specific behaviour goes in `project/src` (function overrides) or
  `config/fnc_manifest.toml` (recompiler configuration).
- Changes to the SDK go in the patches in `patches/`. Android-only changes go
  in `patches/rexglue-sdk-android.patch`, which is applied last by
  `scripts/build-android.sh`.
- Android app changes go in `android/`.
- Keep comments short and factual: what a hook does and why it is needed.
