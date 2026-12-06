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
    parser.add_argument("--aar",action="store_true")
    parser.add_argument("--independent",action="store_true")
    args=parser.parse_args()
    root=args.root.resolve()
    out=args.output.resolve()
    allowed=(root/"app/build").resolve()
    if not out.is_relative_to(allowed) or out==allowed:
        raise SystemExit("Output must be inside app/build")
    upstream=root/("common-independent" if args.independent else "common-ui-upstream")
    if args.independent:
        subprocess.check_call(["python3",str(root/"tools/verify_independent_common.py")])
        pinned=json.loads((root/"common-independent.lock.json").read_text())["commit"]
    else:
        pinned=(root/"common-ui.lock").read_text().strip()
    actual=subprocess.check_output(["git","-C",str(upstream),"rev-parse","HEAD"],text=True).strip()
    if actual!=pinned:
        raise SystemExit("Shared UI revision differs from common-ui.lock")
    version_lock=json.loads((root/("common-independent.lock.json" if args.independent else "common-ui.version.json")).read_text(encoding="utf-8"))
    upstream_version=json.loads((upstream/"common-version.json").read_text(encoding="utf-8"))
    for key in ("version","apiMajor","sourceLayout"):
        if version_lock.get(key)!=upstream_version.get(key):
            raise SystemExit("Shared library version contract differs: "+key)
    if version_lock.get("sourceLayout")!=1:
        raise SystemExit("Unsupported common source layout")
    status=subprocess.check_output(["git","-C",str(upstream),"status","--porcelain","--untracked-files=all","--",
        "common-ui/src","common-hook/src","common-media","common-version.json"],text=True).strip()
    if status:
        raise SystemExit("Pinned common library sources have local modifications")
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
        independent_exclude=set(spec.get("independentExclude",[])) if args.independent else set()
        domain_root=root/"common-ui-adapter/domain"
        domain_files=set()
        if args.independent:
            migration=json.loads((domain_root/"migration.json").read_text(encoding="utf-8"))
            for entry in migration["files"]:
                origin=upstream/entry["source"]
                shared=entry.get("sharedSource")
                if shared:
                    if shared!=entry["source"].replace("common-hook/","common-media/",1):
                        raise SystemExit("Invalid shared media mapping")
                    local=upstream/shared
                    source_root=upstream/"common-media/src/main"
                    if (root/entry["destination"]).exists():
                        raise SystemExit("Duplicate consumer media source: "+entry["destination"])
                else:
                    local=root/entry["destination"]
                    source_root=domain_root/"src/main"
                if not local.is_file() or not local.resolve().is_relative_to(source_root.resolve()):
                    raise SystemExit("Missing domain source: "+str(local))
                if origin.exists():
                    raise SystemExit("Domain also packaged in base library: "+entry["source"])
                if local.suffix==".kt":
                    relative=local.relative_to(source_root/"kotlin")
                    domain_files.add(str(relative))
                    dest=stage/relative
                    dest.parent.mkdir(parents=True,exist_ok=True)
                    shutil.copy2(local,dest)
            independent_exclude-=domain_files
        for name in sorted(independent_exclude):
            if not (upstream/"common-hook/src/main/kotlin"/name).is_file():
                raise SystemExit("Missing migrated common Hook implementation: "+name)
            (stage/name).unlink()
        if args.aar:
            subprocess.check_call(["python3",str(upstream/"common-build/aar_manifest.py"),"verify"])
            for src in (source,upstream/"common-hook/src/main/kotlin"):
                for file in src.rglob("*.kt"):
                    if (stage/file.relative_to(src)).exists():
                        raise SystemExit("Duplicate shared source in AAR mode: "+str(file.relative_to(src)))
        sources=(root/"common-ui-adapter/src/main/kotlin",) if args.aar else (source,upstream/"common-hook/src/main/kotlin",root/"common-ui-adapter/src/main/kotlin")
        for src in sources:
            for file in src.rglob("*.kt"):
                dest=stage/file.relative_to(src)
                if dest.exists():
                    raise SystemExit("Duplicate shared source: "+str(file.relative_to(src)))
                dest.parent.mkdir(parents=True,exist_ok=True)
                shutil.copy2(file,dest)
        patches=spec["patches"]+(spec.get("independentPatches",[]) if args.independent else [])
        for patch in patches:
            # A migrated file is compiled from the pinned library, never patched in the app overlay.
            if patch["file"] in independent_exclude or patch["file"] in domain_files:
                continue
            dest=stage/patch["file"]
            data=dest.read_text(encoding="utf-8")
            before=patch["before"]
            expected=patch.get("expectedCount",1)
            if type(expected) is not int or expected<1 or data.count(before)!=expected:
                raise SystemExit("Shared adapter anchor count mismatch: "+patch["file"]+": "+before[:80])
            dest.write_text(data.replace(before,patch["after"],expected),encoding="utf-8")
        if out.exists():
            shutil.rmtree(out)
        stage.rename(out)
    print("Verified YCommon "+version_lock["version"]+" overlay "+pinned)

if __name__=="__main__":
    main()
