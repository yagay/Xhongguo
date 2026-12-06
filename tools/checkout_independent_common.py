#!/usr/bin/env python3
"""Fetch the locked public YCommon into a new checkout; never overwrite local work."""
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile

root=Path(__file__).resolve().parent.parent
lock=json.loads((root/"common-independent.lock.json").read_text())
commit=lock["commit"]
if lock["repository"]!="yagay/YCommon" or not re.fullmatch(r"[0-9a-f]{40}",commit):
    raise SystemExit("Invalid YCommon dependency lock")
dest=root/"common-independent"
if not dest.exists():
    with tempfile.TemporaryDirectory(prefix=".common-checkout-",dir=root) as tmp:
        checkout=Path(tmp)/"checkout"
        subprocess.check_call(["git","init",str(checkout)])
        subprocess.check_call(["git","-C",str(checkout),"remote","add","origin","https://github.com/yagay/YCommon.git"])
        subprocess.check_call(["git","-C",str(checkout),"fetch","--depth=1","origin",commit])
        subprocess.check_call(["git","-C",str(checkout),"checkout","--detach",commit])
        if dest.exists():
            raise SystemExit("YCommon destination appeared; refusing overwrite")
        checkout.rename(dest)
else:
    print("Existing YCommon checkout will only be verified; no files changed.")
subprocess.check_call([sys.executable,str(root/"tools/verify_independent_common.py")])
