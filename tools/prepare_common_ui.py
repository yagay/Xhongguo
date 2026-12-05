#!/usr/bin/env python3
"""Build an isolated, pinned source overlay. Never write the original app source."""
import argparse
import json
import pathlib
import shutil
import subprocess
import tempfile

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("--root",type=pathlib.Path,required=True)
    parser.add_argument("--output",type=pathlib.Path,required=True)
    args=parser.parse_args()
    root=args.root.resolve()
    out=args.output.resolve()
    allowed=(root/"app/build").resolve()
    if not out.is_relative_to(allowed) or out==allowed:
        raise SystemExit("Output must be inside app/build")
    upstream=root/"common-ui-upstream"
    pinned=(root/"common-ui.lock").read_text().strip()
    actual=subprocess.check_output(["git","-C",str(upstream),"rev-parse","HEAD"],text=True).strip()
    if actual!=pinned:
        raise SystemExit("Shared UI revision differs from common-ui.lock")
    source=upstream/"common-ui/src/main/kotlin"
    if not (source/"com/yagay/xhongguo/ui/SharedNavigation.kt").is_file():
        raise SystemExit("Initialize common-ui-upstream with git submodule update --init")
    if not (upstream/"common-hook/src/main/kotlin/com/yagay/hook/ResolutionCore.kt").is_file():
        raise SystemExit("Shared Hook source missing from pinned revision")
    if not (upstream/"common-hook/src/main/java/com/yagay/hook/RegistrationGate.java").is_file():
        raise SystemExit("Shared Hook registration source missing")
    spec=json.loads((root/"common-ui-adapter/patches.json").read_text(encoding="utf-8"))
    out.parent.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="common-ui-",dir=out.parent) as temp:
        stage=pathlib.Path(temp)/"kotlin"
        shutil.copytree(root/"app/src/main/kotlin",stage)
        for name in spec["exclude"]:
            (stage/name).unlink()
        for src in (source,upstream/"common-hook/src/main/kotlin",root/"common-ui-adapter/src/main/kotlin"):
            for file in src.rglob("*.kt"):
                dest=stage/file.relative_to(src)
                if dest.exists():
                    raise SystemExit("Duplicate shared source: "+str(file.relative_to(src)))
                dest.parent.mkdir(parents=True,exist_ok=True)
                shutil.copy2(file,dest)
        for patch in spec["patches"]:
            dest=stage/patch["file"]
            data=dest.read_text(encoding="utf-8")
            before=patch["before"]
            if before not in data:
                raise SystemExit("Shared adapter anchor missing: "+patch["file"]+": "+before[:80])
            dest.write_text(data.replace(before,patch["after"]),encoding="utf-8")
        if out.exists():
            shutil.rmtree(out)
        stage.rename(out)
    print("Verified common UI overlay "+pinned)

if __name__=="__main__":
    main()
