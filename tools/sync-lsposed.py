#!/usr/bin/env python3
"""Mirror verified, already-published releases; never rebuild or expose signing keys."""
import base64
from create_update_manifest import signing_certificate
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

SOURCE = 'yagay/Xhongguo-release'
TARGET = 'Xposed-Modules-Repo/io.github.yagay.xhongguo'
ROOT = Path(__file__).resolve().parents[1]


def gh(token, *args, payload=None, missing_ok=False):
    env = dict(os.environ, GH_TOKEN=token, GH_PROMPT_DISABLED='1')
    command = ['gh', *args]
    if payload is not None:
        command += ['--input', '-']
    result = subprocess.run(command, input=json.dumps(payload) if payload is not None else None,
                            text=True, capture_output=True, env=env, timeout=180)
    if result.returncode:
        if missing_ok and '(HTTP 404)' in result.stderr:
            return None
        if '(HTTP 403)' in result.stderr:
            raise RuntimeError('GitHub denied access (403). Check token scope, expiry and organization policy.')
        raise RuntimeError(f'GitHub operation failed: {result.stderr.strip()}')
    return result.stdout


def api(token, repo, path='', method='GET', data=None, missing_ok=False):
    result = gh(token, 'api', f'repos/{repo}{path}', '--method', method,
                payload=data, missing_ok=missing_ok)
    return None if result is None else (json.loads(result) if result.strip() else {})


def exact_uploaded_asset(release, name):
    matches = [asset for asset in release.get('assets', [])
               if asset.get('name') == name and asset.get('state') == 'uploaded']
    if len(matches) != 1 or not matches[0].get('id'):
        raise ValueError(f'Release is missing one complete asset: {name}')
    return matches[0]


def download_release_asset(token, repo, asset, destination):
    destination = Path(destination)
    destination.parent.mkdir(parents=True, exist_ok=True)
    env = dict(os.environ, GH_TOKEN=token, GH_PROMPT_DISABLED='1')
    command = [
        'gh', 'api', f'repos/{repo}/releases/assets/{asset["id"]}',
        '-H', 'Accept: application/octet-stream',
    ]
    with destination.open('wb') as stream:
        result = subprocess.run(
            command,
            stdout=stream,
            stderr=subprocess.PIPE,
            text=True,
            env=env,
            timeout=180,
        )
    if result.returncode:
        destination.unlink(missing_ok=True)
        if '(HTTP 403)' in result.stderr:
            raise RuntimeError(
                'GitHub denied asset download (403). Check token scope, expiry and organization policy.'
            )
        raise RuntimeError(f'GitHub asset download failed: {result.stderr.strip()}')
    if not destination.is_file() or destination.stat().st_size == 0:
        destination.unlink(missing_ok=True)
        raise RuntimeError(f'GitHub asset download returned an empty file: {asset.get("name", "unknown")}')
    return destination


PACKAGE = 'io.github.yagay.xhongguo'
APK_NAME = 'Xhongguo-lsposed-release.apk'
MANIFEST_NAME = 'latest-lsposed.json'
PINNED_CERT = (ROOT / 'signing/release-certificate.sha256').read_text().strip().lower()


def checked_tag(value):
    if value and not re.fullmatch(r'v1\.1\.0-release\.[1-9][0-9]{0,7}', value):
        raise ValueError('Expected source release tag v1.1.0-release.N')
    return value


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def verify_metadata(tag, badging, signature, manifest, apk):
    if not checked_tag(tag):
        raise ValueError('Expected source release tag v1.1.0-release.N')
    version = tag[1:]
    match = re.search(r"^package: name='([^']+)' versionCode='([0-9]{1,10})' versionName='([^']+)'", badging, re.M)
    if not match or match[1] != PACKAGE or match[3] != version or 'application-debuggable' in badging:
        raise ValueError('APK package/version name/debuggable state does not match the LSPosed distribution')
    # New releases use chronological version codes; legacy releases use sequence-based codes.
    # The signed APK is authoritative, and the published manifest must agree with it.
    code = int(match[2])
    if not 0 < code <= 2147483647 or type(manifest.get('versionCode')) is not int or manifest['versionCode'] != code:
        raise ValueError('Published LSPosed manifest versionCode does not match the signed APK versionCode')
    actual = signing_certificate(signature)
    if actual != PINNED_CERT:
        raise ValueError('APK does not use the pinned Xhongguo Release certificate')
    expected = dict(packageName=PACKAGE, versionName=version, versionCode=code, tag=tag,
                    channel='release', sha256=digest(apk), signerSha256=PINNED_CERT, size=apk.stat().st_size)
    if not 0 < expected['size'] <= 67108864 or any(manifest.get(k) != v for k, v in expected.items()):
        raise ValueError('Published LSPosed manifest does not match verified APK')
    return code, version


def document_sections(text):
    return re.findall(r'<!--\s*section:([a-z0-9_-]+)\s*-->', text)


def verify_bilingual_docs():
    chinese = (ROOT / 'docs/lsposed/README.md').read_text()
    english = (ROOT / 'docs/lsposed/README.en.md').read_text()
    zh_sections = document_sections(chinese)
    en_sections = document_sections(english)
    if not zh_sections or zh_sections != en_sections:
        raise ValueError(
            'LSPosed Chinese and English documentation sections are out of sync. '
            'Update README.md and README.en.md together with matching section markers.'
        )


def sync_document(token, name):
    path = '/' + 'contents/' + name
    current = api(token, TARGET, path, missing_ok=True)
    content = (ROOT / 'docs/lsposed' / name).read_bytes()
    if current and base64.b64decode(current['content']) == content:
        return
    data = {'message': f'docs: update {name} from Xhongguo source repository',
            'content': base64.b64encode(content).decode()}
    if current:
        data['sha'] = current['sha']
    api(token, TARGET, path, 'PUT', data)


def find_release(token, tag):
    page = 1
    while True:
        releases = api(token, TARGET, f'/releases?per_page=100&page={page}')
        for release in releases:
            if release['tag_name'] == tag:
                return release
        if len(releases) < 100:
            return None
        page += 1


def asset_plan(assets, files, download):
    missing = []
    for path in files:
        matches = [a for a in assets if a['name'] == path.name]
        if not matches:
            missing.append(path)
            continue
        if len(matches) != 1 or matches[0].get('state') != 'uploaded':
            raise ValueError(f'Incomplete or duplicate official asset: {path.name}')
        asset = matches[0]
        expected = 'sha256:' + digest(path)
        actual = asset.get('digest') or ('sha256:' + digest(download(asset)))
        if actual != expected:
            raise ValueError(f'Official asset differs: {path.name}; refusing to overwrite this version')
    return missing


def latest_official_code(token):
    page = 1
    latest = 0
    while True:
        releases = api(token, TARGET, f'/releases?per_page=100&page={page}')
        for release in releases:
            if not release['draft'] and not release['prerelease']:
                m = re.fullmatch(r'([0-9]+)-1\.1\.0-release\.[0-9]+', release['tag_name'])
                if m:
                    latest = max(latest, int(m[1]))
        if len(releases) < 100:
            return latest
        page += 1


def main():
    verify_bilingual_docs()
    source_token = os.environ['SOURCE_TOKEN']
    target_token = os.environ['LSPOSED_PUBLISH_TOKEN']
    if not source_token or not target_token:
        raise ValueError('Configure RELEASE_PUBLISH_TOKEN and LSPOSED_PUBLISH_TOKEN in source Actions secrets')
    requested = checked_tag(os.environ.get('SOURCE_TAG', '').strip())
    source = api(source_token, SOURCE, '/releases/' + ('tags/' + requested if requested else 'latest'))
    tag = checked_tag(source['tag_name'])
    if not tag or source['draft'] or source['prerelease']:
        raise ValueError('Only published stable releases can be synchronized')
    source_assets = {name: exact_uploaded_asset(source, name) for name in (APK_NAME, MANIFEST_NAME)}
    # release.29 predates the changelog asset. Future releases mirror it verbatim.
    has_changelog = any(a.get('name') == 'CHANGELOG.md' for a in source.get('assets', []))
    if has_changelog:
        source_assets['CHANGELOG.md'] = exact_uploaded_asset(source, 'CHANGELOG.md')
    with tempfile.TemporaryDirectory(prefix='xhongguo-lsposed-sync-') as directory:
        directory = Path(directory)
        for name, asset in source_assets.items():
            download_release_asset(source_token, SOURCE, asset, directory / name)
        apk = directory / APK_NAME
        manifest = json.loads((directory / MANIFEST_NAME).read_text())
        build_tools = Path(os.environ['ANDROID_HOME']) / 'build-tools/36.0.0'
        signature = subprocess.check_output([str(build_tools / 'apksigner'), 'verify', '--verbose',
                                             '--print-certs', str(apk)], text=True, timeout=60)
        badging = subprocess.check_output([str(build_tools / 'aapt'), 'dump', 'badging', str(apk)],
                                           text=True, timeout=60)
        code, version = verify_metadata(tag, badging, signature, manifest, apk)
        official_tag = f'{code}-{version}'
        # Older requested versions may not replace the newest official version.
        if latest_official_code(target_token) > code:
            print(f'Newer official release already exists; skipping {official_tag}')
            return
        # Only one APK goes to the official repository, with deterministic verification files.
        checksum = directory / 'SHA256SUMS.txt'
        checksum.write_text(f'{digest(apk)}  {apk.name}\n')
        signature_file = directory / 'signature.txt'
        signature_file.write_text(f'Package: {PACKAGE}\nVersion: {version}\nVersion code: {code}\nCertificate SHA-256: {PINNED_CERT}\n')
        files = [apk, checksum, signature_file]
        if has_changelog:
            changelog = directory / 'CHANGELOG.md'
            if changelog.read_text(encoding='utf-8').strip() != (source.get('body') or '').strip():
                raise ValueError('Published CHANGELOG.md does not match Release notes')
            files.append(changelog)
        metadata = api(target_token, TARGET)
        if metadata.get('private') or not metadata.get('default_branch'):
            raise ValueError('Official repository must be public and initialized')
        branch = api(target_token, TARGET, '/branches/' + metadata['default_branch'], missing_ok=True)
        if not branch:
            raise ValueError('Official repository has no initialized default branch; create README.md first')
        if not metadata.get('description'):
            raise ValueError('Set the official repository Description before synchronization')
        release = find_release(target_token, official_tag)
        def download(asset):
            return download_release_asset(target_token, TARGET, asset, directory / 'existing' / asset['name'])
        existing = release['assets'] if release else []
        if any(a['name'].lower().endswith('.apk') and a['name'] != APK_NAME for a in existing):
            raise ValueError('Unexpected APK on the official release; manual review required')
        missing = asset_plan(existing, files, download)
        for document in ('README.md', 'README.en.md', 'SUMMARY', 'SUMMARY.en'):
            sync_document(target_token, document)
        body = (source.get('body') or '') + (
            f'\n\n原始发布 / Original release: https://github.com/{SOURCE}/releases/tag/{tag}\n'
            f'\n包名 / Package: `{PACKAGE}`\n版本码 / Version code: {code}\n'
            f'\n签名 / Signing certificate SHA-256: `{PINNED_CERT}`\n'
            '\n要求 / Requirements: libxposed API 102; Android 10 (API 29)+.\n'
            '\n请不要同时启用两个发行版的相同作用域 / Do not enable both editions for the same scope.\n'
        )
        if release is None:
            release = api(target_token, TARGET, '/releases', 'POST', {
                'tag_name': official_tag, 'target_commitish': metadata['default_branch'],
                'name': version, 'body': body, 'draft': True, 'prerelease': False})
        if missing:
            gh(target_token, 'release', 'upload', official_tag, '--repo', TARGET, *[str(path) for path in missing])
        # Re-read and verify every uploaded asset before making a draft public.
        verified = api(target_token, TARGET, f'/releases/{release["id"]}')
        if asset_plan(verified['assets'], files, download):
            raise ValueError('Official release assets are incomplete')
        if verified['draft'] or missing or verified.get('body') != body or verified.get('name') != version:
            api(target_token, TARGET, f'/releases/{release["id"]}', 'PATCH', {
                'name': version, 'body': body, 'draft': False, 'prerelease': False, 'make_latest': 'true'})
        url = f'https://github.com/{TARGET}/releases/tag/{official_tag}'
        print(f'Synchronized verified release: {url}')
        if os.environ.get('GITHUB_STEP_SUMMARY'):
            with open(os.environ['GITHUB_STEP_SUMMARY'], 'a') as summary:
                summary.write(f'Synchronized [{official_tag}]({url}); APK matches the already-published LSPosed variant.\n')


if __name__ == '__main__':
    try:
        main()
    except (ValueError, RuntimeError, subprocess.SubprocessError, OSError, KeyError) as error:
        raise SystemExit(str(error))
