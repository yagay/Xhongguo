#!/usr/bin/env python3
"""Generate one public-safe bilingual changelog; raw Git history stays private."""
import argparse
import json
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
TAG = re.compile(r"v1\.1\.0-release\.([1-9][0-9]{0,7})")
CATEGORIES = {
    "feature": ("新增功能", "New features"),
    "fix": ("问题修复", "Bug fixes"),
    "performance": ("性能与稳定性", "Performance and stability"),
    "ui": ("界面与体验", "Interface and usability"),
    "compatibility": ("兼容性", "Compatibility"),
    "release": ("发布与文档", "Release and documentation"),
}
MAX_MANIFEST_BYTES = 32768
PUBLIC = "https://github.com/yagay/Xhongguo-release"


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, text=True)


def sequence(tag):
    match = TAG.fullmatch(tag)
    if not match:
        raise ValueError("Invalid stable release tag: " + tag)
    return int(match[1])


def select_previous(releases, tag):
    n = sequence(tag)
    candidates = [r["tag_name"] for r in releases
                  if not r.get("draft") and not r.get("prerelease")
                  and TAG.fullmatch(r["tag_name"]) and sequence(r["tag_name"]) < n]
    return max(candidates, key=sequence) if candidates else None


def parse_fragment(raw):
    data = json.loads(raw)
    if set(data) != {"category", "zh", "en"} or data["category"] not in CATEGORIES:
        raise ValueError("Change fragment requires category, zh, en")
    for lang in ("zh", "en"):
        value = data[lang]
        if not isinstance(value, str) or not value.strip() or len(value) > 1800 or "\n" in value or "\r" in value:
            raise ValueError("Each language must be a nonempty, single-line public summary (max 1800 chars)")
    return data


def format_sections(fragments, lang):
    index = 0 if lang == "zh" else 1
    lines = []
    for category, names in CATEGORIES.items():
        items = [f[lang] for f in fragments if f["category"] == category]
        if items:
            lines.extend(["### " + names[index], *["- " + item for item in items], ""])
    if not lines:
        lines = ["- 无新增用户可见变更。" if lang == "zh" else "- No new user-visible changes.", ""]
    return "\n".join(lines)


def render(tag, previous, fragments, commits, code, cert):
    prev = previous or "—"
    compare = f"[{prev}]({PUBLIC}/releases/tag/{prev})" if previous else prev
    return (
        f"# X红果 / Xhongguo {tag[1:]}\n\n"
        f"版本码 / Version code: {code}\n\n"
        f"上一正式版 / Previous stable release: {compare}\n\n"
        f"开发提交数 / Development commits: {commits}\n\n"
        "## 中文\n\n" + format_sections(fragments, "zh") +
        "\n### 安装与升级\n\n"
        "- 原包名与 LSPosed 版独立安装、独立更新；切换前备份设置，不同时启用相同作用域。\n"
        "- Android 10+，现代 libxposed API 102。构建及签名验证不代表全部功能已真机验证。\n\n"
        "## English\n\n" + format_sections(fragments, "en") +
        "\n### Installation and upgrade\n\n"
        "- The two application IDs install and update separately. Back up settings before switching; never enable both for the same scope.\n"
        "- Android 10+ and modern libxposed API 102. Build and signature verification do not establish device compatibility.\n\n"
        f"签名证书 / Signing certificate SHA-256: `{cert}`\n"
    )


def manifest_notes(manifest, notes, tag):
    # Preserve the 32 KiB reader limit of already-installed versions.
    result = dict(manifest, notes=notes)
    def encode(obj):
        return (json.dumps(obj, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    if len(encode(result)) > MAX_MANIFEST_BYTES:
        result["notes"] = notes[:6000] + "\n\n完整更新日志 / Full changelog: " + PUBLIC + "/releases/tag/" + tag
    if len(encode(result)) > MAX_MANIFEST_BYTES:
        raise ValueError("Update manifest exceeds legacy reader limit")
    return encode(result)


def collect(previous):
    if previous:
        subprocess.run(["git", "merge-base", "--is-ancestor", previous, "HEAD"], cwd=ROOT, check=True)
        diff = git("diff", "--name-status", "--no-renames", previous, "HEAD").splitlines()
        files = []
        for line in diff:
            status, path = line.split("\t", 1)
            if path.startswith("docs/changes/") and path.endswith(".json"):
                if status != "A":
                    raise ValueError("Released changelog fragments are immutable: " + path)
                files.append(path)
        relevant = any(line.split("\t", 1)[1].startswith(("app/", "tools/", ".github/workflows/", "docs/", "gradle/")) for line in diff)
        if relevant and not files:
            raise ValueError("Add a bilingual docs/changes/*.json fragment for this release")
        rev = previous + "..HEAD"
    else:
        files = [str(p.relative_to(ROOT)) for p in (ROOT / "docs/changes").glob("*.json")]
        rev = "HEAD"
    fragments = [parse_fragment((ROOT / p).read_text(encoding="utf-8")) for p in sorted(files)]
    history = git("log", "--format=%h %ad %s", "--date=short", rev)
    count = int(git("rev-list", "--count", rev).strip())
    return fragments, history, count


def validate_release_manifests(tag, expected_code, manifests):
    if type(expected_code) is not int or not 100000035 < expected_code <= 2100000000:
        raise ValueError("Invalid signed Release versionCode")
    if len(manifests) != 2 or any(
        manifest.get("tag") != tag or manifest.get("versionName") != tag[1:]
        or type(manifest.get("versionCode")) is not int or manifest["versionCode"] != expected_code
        for manifest in manifests
    ):
        raise ValueError("Signed APK manifests must match the assigned versionCode and Release tag")
    return expected_code


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--tag", required=True)
    parser.add_argument("--version-code", required=True, type=int)
    parser.add_argument("--public-releases", required=True, type=Path)
    parser.add_argument("--assets", required=True, type=Path)
    parser.add_argument("--private-history", required=True, type=Path)
    args = parser.parse_args()
    sequence(args.tag)
    releases = json.loads(args.public_releases.read_text())
    previous = select_previous(releases, args.tag)
    if previous:
        # Source mirror tags track the actual source revision, not public repo commits.
        try:
            git("rev-parse", "--verify", previous + "^{commit}")
        except subprocess.CalledProcessError as error:
            raise ValueError("Previous public release is missing its private source tag; restore the actual source tag before publishing") from error
    fragments, history, count = collect(previous)
    cert = (ROOT / "signing/release-certificate.sha256").read_text().strip()
    manifest_paths = [args.assets / name for name in ("latest.json", "latest-lsposed.json")]
    manifests = [json.loads(path.read_text()) for path in manifest_paths]
    code = validate_release_manifests(args.tag, args.version_code, manifests)
    notes = render(args.tag, previous, fragments, count, code, cert)
    args.private_history.parent.mkdir(parents=True, exist_ok=True)
    args.private_history.write_text(f"Private source history: {previous or 'initial'} -> {args.tag}\n\n{history}", encoding="utf-8")
    (args.assets / "CHANGELOG.md").write_text(notes, encoding="utf-8")
    for path, manifest in zip(manifest_paths, manifests):
        path.write_bytes(manifest_notes(manifest, notes, args.tag))
    print(f"Generated bilingual changelog: {len(fragments)} public entries, {count} private commits")


if __name__ == "__main__":
    main()
