#!/usr/bin/env python3
"""Fails if anything real from the private SMS export appears in a tracked file
or in a commit message.

Checks transaction IDs, phone numbers and every value in private-settings.properties.
Reports the file, the line number and the kind of value. Never prints the value.

  python3 scripts/audit.py              scan tracked files
  python3 scripts/audit.py --range A..B also scan the messages of those commits
  python3 scripts/audit.py --self-test  prove the scanner catches a real value
"""
import glob, os, re, subprocess, sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SETTINGS = os.path.join(ROOT, "private-settings.properties")
MIN_LENGTH = 6

ID_AT_START = re.compile(r"^\s*([A-Z0-9]{9,12})[. ]")
ID_LABELLED = re.compile(r"(?:MPESA ID|MPESA Ref|MPESA ref|TID|Trans ID|Ref\.?|Ref:)[: ]+([A-Z0-9]{8,14})\b")
PHONE = re.compile(r"(?<!\d)(?:\+?254|0)(7\d{8}|1\d{8})(?!\d)")

def looks_like_id(token):
    return any(c.isdigit() for c in token) and any(c.isalpha() for c in token)

def collect():
    """Returns {value: kind} for everything that must never be published."""
    found = {}
    for export in glob.glob(os.path.join(ROOT, "docs", "private", "*.xml")):
        for sms in ET.parse(export).getroot():
            address = sms.attrib.get("address", "")
            body = sms.attrib.get("body", "")
            digits = re.sub(r"\D", "", address)
            if len(digits) >= 9:
                found[digits[-9:]] = "phone number"
            m = ID_AT_START.match(body)
            if m and looks_like_id(m.group(1)):
                found[m.group(1)] = "transaction ID"
            for token in ID_LABELLED.findall(body):
                if looks_like_id(token):
                    found[token] = "transaction ID"
            for token in PHONE.findall(body):
                found[token] = "phone number"
    if os.path.exists(SETTINGS):
        for line in open(SETTINGS, encoding="utf-8"):
            if "=" not in line or line.startswith("#"):
                continue
            key, value = line.rstrip("\n").split("=", 1)
            if key.startswith("corpus."):
                continue
            for part in value.split(","):
                part = part.strip()
                if len(part) >= MIN_LENGTH:
                    found[part] = "private setting"
    return {v: k for v, k in found.items() if len(v) >= MIN_LENGTH}

def scan(text, secrets_map):
    """Yields (line number, kind) for each line that contains a private value."""
    lowered_map = {v.lower(): k for v, k in secrets_map.items()}
    for number, line in enumerate(text.splitlines(), 1):
        lowered = line.lower()
        for value, kind in lowered_map.items():
            if value in lowered:
                yield number, kind
                break

def git(*args):
    return subprocess.run(["git", "-C", ROOT, *args], capture_output=True, text=True, check=True).stdout

def main():
    secrets_map = collect()
    if not secrets_map:
        print("audit: no private data on this machine, nothing to compare against. Skipped.")
        return 0
    if "--self-test" in sys.argv:
        sample = next(v for v, k in secrets_map.items() if k == "transaction ID")
        caught = list(scan("first line\nvalue = " + sample + "\n", secrets_map))
        clean = list(scan("nothing private here\n", secrets_map))
        ok = caught == [(2, "transaction ID")] and clean == []
        print("audit self-test:", "passed" if ok else "FAILED")
        return 0 if ok else 1
    problems = []
    for path in git("ls-files").splitlines():
        full = os.path.join(ROOT, path)
        try:
            text = open(full, encoding="utf-8").read()
        except (UnicodeDecodeError, FileNotFoundError, IsADirectoryError):
            continue
        for number, kind in scan(text, secrets_map):
            problems.append(f"{path}:{number}: contains a real {kind}")
    if "--range" in sys.argv:
        commit_range = sys.argv[sys.argv.index("--range") + 1]
        for number, kind in scan(git("log", "--format=%B", commit_range), secrets_map):
            problems.append(f"commit messages, line {number}: contains a real {kind}")
    if problems:
        print("audit: FAILED")
        for problem in problems:
            print("  " + problem)
        return 1
    print(f"audit: passed ({len(secrets_map)} private values checked against tracked files)")
    return 0

if __name__ == "__main__":
    sys.exit(main())
