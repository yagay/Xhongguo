#!/usr/bin/env python3
"""Regression guard for obvious fixed-hook patterns in newly added Kotlin code.

This is deliberately conservative: it is not a Kotlin parser, and passing it
does not prove dynamic compatibility. Existing code is not silently certified.
"""
from pathlib import Path
import os
import re
import subprocess
import sys
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = "app/src/main/kotlin/"
REGISTRAR = "hooks/hook/NativeHookRegistrar.kt"
# Obvious short obfuscated binary names, not stable semantic class names.
OBFUSCATED = re.compile(r'Class\s*\.\s*forName\s*\(\s*"((?:[a-z][a-z0-9]{0,3}\.)+[a-zA-Z][a-zA-Z0-9]{0,3}(?:\$[a-zA-Z0-9]{1,4})*)"')
RESOURCE_ID = re.compile(r'(?<![\w])0x7[fF][0-9a-fA-F]{6}\b')
RAW_HOOK = re.compile(r'\b(?:module|xposed|mainHook)\s*\.\s*hook\s*\(')
METHOD_INDEX = re.compile(r'\b(?:declaredMethods|declaredFields|declaredConstructors)\s*\[\s*\d+\s*\]')

def violations(path, line):
    code = line.strip()
    if not code or code.startswith(("//", "/*", "*", "*/")):
        return []
    result = []
    if OBFUSCATED.search(code):
        result.append("literal obfuscated class lookup; use semantic discovery and validated signature")
    if RESOURCE_ID.search(code):
        result.append("literal host-style resource ID; resolve resource semantics dynamically")
    if METHOD_INDEX.search(code):
        result.append("numeric reflection member index; match structural signature")
    if not path.endswith(REGISTRAR) and RAW_HOOK.search(code):
        result.append("physical Hook registration outside shared registrar")
    return result

def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, text=True)

def base_revision():
    requested = os.environ.get("HOOK_POLICY_BASE", "").strip()
    if requested and requested != "0" * 40:
        # Do not silently fall back when an explicit comparison is unavailable.
        return git("rev-parse", "--verify", requested + "^{commit}").strip()
    return git("rev-parse", "--verify", "HEAD^").strip()

def main():
    try:
        base = base_revision()
        diff = git("diff", "--no-ext-diff", "--unified=0", base, "HEAD", "--", SOURCE)
    except subprocess.CalledProcessError as error:
        print("Hook policy check could not establish the Git comparison:", error, file=sys.stderr)
        return 1
    path = ""
    line_no = 0
    errors = []
    for line in diff.splitlines():
        if line.startswith("+++ "):
            path = line[6:] if line.startswith("+++ b/") else ""
        elif line.startswith("@@"):
            match = re.search(r"\+(\d+)(?:,\d+)? @@", line)
            line_no = int(match.group(1)) if match else 0
        elif line.startswith("+") and path.endswith(".kt"):
            for issue in violations(path, line[1:]):
                errors.append(f"{path}:{line_no}: {issue}")
            line_no += 1
        elif line.startswith(" "):
            line_no += 1
    if errors:
        print("\n".join(errors), file=sys.stderr)
        print("FAIL: follow AGENTS.md and docs/FEATURE_HOOK_CONTRACT_RULES.md", file=sys.stderr)
        return 1
    print("PASS: no obvious newly added prohibited Hook patterns; semantic review and device validation still required")
    return 0

class PolicyTests(unittest.TestCase):
    def test_reject_fixed_class(self):
        self.assertTrue(violations("Test.kt", 'val t = Class.forName("a1.b2")'))
    def test_reject_resource(self):
        self.assertTrue(violations("Test.kt", "view.id == 0x7f080123"))
    def test_reject_reflection_index(self):
        self.assertTrue(violations("Test.kt", "type.declaredMethods[0]"))
    def test_reject_registration_bypass(self):
        self.assertTrue(violations("Test.kt", "module.hook(member).intercept(hooker)"))
    def test_allow_registrar(self):
        self.assertFalse(violations(REGISTRAR, "module.hook(member).intercept(hooker)"))
    def test_allow_stable_api_and_comment(self):
        self.assertFalse(violations("Test.kt", 'Class.forName("android.view.View")'))
        self.assertFalse(violations("Test.kt", "// old reference 0x7f080123"))

if __name__ == "__main__":
    suite = unittest.defaultTestLoader.loadTestsFromTestCase(PolicyTests)
    if not unittest.TextTestRunner(verbosity=1).run(suite).wasSuccessful():
        sys.exit(1)
    sys.exit(main())
