# CapCraft provenance

Imported into ClariStatus as a normal folder on 2026-12-15 (step 2),
replacing the former git submodule. No editor behaviour or encode
settings changed in the import.

- Source repository: https://github.com/banishwor/capcraft-android
- Imported commit: `d06b7e685f31b2cb87316899eae3a2e51104f517`
  (export auto-retry fix, CapCraft PR #3; merged to that repo's main as
  `4b6d2f4`)
- Original upstream: https://github.com/bearcraft-studios/capcraft-android
  main `31b4109` (2026-11-04), via the ClariStatus library/handoff fork
  changes (library conversion, export handoff, home variant, auto-retry).
- Licence: AGPL-3.0-or-later. `LICENSE`, `NOTICE` and
  `THIRD_PARTY_NOTICES.md` in this folder are preserved verbatim from the
  imported commit; the combined work's notices are at the repo root.

## Updating from upstream

There is no submodule pointer to bump. To take upstream changes, diff
the upstream/fork tree against this folder, apply the wanted changes in
a normal ClariStatus PR, update the imported-commit line above, and get
the usual review + exact-head CI before merge. Never overwrite local
ClariStatus changes (library conversion, handoff, home, auto-retry)
without checking each one.
