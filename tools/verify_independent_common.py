#!/usr/bin/env python3
"""Verify an independently checked-out, explicitly pinned private YCommon."""
import json
from pathlib import Path
import subprocess
import sys

root=Path(__file__).resolve().parent.parent
upstream=root/"common-independent"
lock=json.loads((root/"common-independent.lock.json").read_text())
def git(*args):
    return subprocess.check_output(["git","-C",str(upstream),*args],text=True).strip()
if not (upstream/".git").exists():
    raise SystemExit("Checkout locked YCommon into common-independent first")
if Path(git("rev-parse","--show-toplevel")).resolve()!=upstream.resolve():
    raise SystemExit("Not an independent YCommon checkout")
if git("rev-parse","HEAD")!=lock["commit"]:
    raise SystemExit("Independent YCommon commit differs from lock")
version=json.loads((upstream/"common-version.json").read_text())
for key in ("version","apiMajor","sourceLayout"):
    if version.get(key)!=lock[key]:
        raise SystemExit("Independent YCommon version mismatch: "+key)
if git("status","--porcelain","--untracked-files=all","--","common-ui/src","common-hook/src","common-media","common-build","common-version.json"):
    raise SystemExit("Independent YCommon has local source/build definition changes")
if sys.argv[1:]==["--aar"]:
    subprocess.check_call(["python3",str(upstream/"common-build/aar_manifest.py"),"verify"])
elif sys.argv[1:]:
    raise SystemExit("Unknown verification option")
print("Verified independent YCommon "+lock["version"]+" "+lock["commit"])
