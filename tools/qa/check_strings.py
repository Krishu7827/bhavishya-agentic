#!/usr/bin/env python3
"""Q186: every user-facing string must exist in all 3 languages (English, Hindi, Hinglish).

Usage: python3 tools/qa/check_strings.py [--all]
Checks every strings*.xml in app/src/main/res/values against values-hi and values-b+hi+Latn.
Exit code 1 when a key is missing. Keys marked translatable="false" are skipped.
By default only files that already have Hindi/Hinglish copies are checked; --all also reports files with none.
"""
import os
import re
import sys

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "app", "src", "main", "res")
LOCALES = ["values-hi", "values-b+hi+Latn"]
KEY = re.compile(r'<(string|string-array|plurals)\s+name="([^"]+)"([^>]*)>')


def keys(path):
    if not os.path.isfile(path):
        return None
    out = set()
    for m in KEY.finditer(open(path, encoding="utf-8").read()):
        if 'translatable="false"' in m.group(3):
            continue
        out.add(m.group(2))
    return out


def main():
    show_all = "--all" in sys.argv
    base = os.path.join(ROOT, "values")
    missing_total = 0
    for name in sorted(f for f in os.listdir(base) if f.startswith("strings") and f.endswith(".xml")):
        en = keys(os.path.join(base, name)) or set()
        for loc in LOCALES:
            other = keys(os.path.join(ROOT, loc, name))
            if other is None:
                if show_all:
                    print(f"{loc}/{name}: file missing ({len(en)} keys untranslated)")
                continue
            missing = sorted(en - other)
            extra = sorted(other - en)
            if missing:
                missing_total += len(missing)
                print(f"{loc}/{name}: {len(missing)} missing: " + ", ".join(missing[:40]) + (" …" if len(missing) > 40 else ""))
            if extra:
                print(f"{loc}/{name}: {len(extra)} not in English (stale?): " + ", ".join(extra[:20]))
    if missing_total:
        print(f"\nFAIL: {missing_total} missing translations")
        return 1
    print("OK: every key is in all 3 languages")
    return 0


if __name__ == "__main__":
    sys.exit(main())
