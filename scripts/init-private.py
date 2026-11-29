#!/usr/bin/env python3
"""Creates private-settings.properties (ignored by Git) beside the private SMS export.

Writes a random key secret, the path of the export, and the message totals the
corpus test expects. Prints nothing taken from any message.
Run:  python3 scripts/init-private.py
"""
import collections, glob, os, re, secrets, sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SETTINGS = os.path.join(ROOT, "private-settings.properties")

def main():
    exports = sorted(glob.glob(os.path.join(ROOT, "docs", "private", "*.xml")))
    if not exports:
        sys.exit("No export found in docs/private/.")
    export = exports[-1]
    existing = {}
    if os.path.exists(SETTINGS):
        for line in open(SETTINGS, encoding="utf-8"):
            if "=" in line and not line.startswith("#"):
                k, v = line.rstrip("\n").split("=", 1)
                existing[k] = v
    total = inbound = 0
    endings = collections.Counter()
    for sms in ET.parse(export).getroot():
        total += 1
        if sms.attrib.get("type") == "1":
            inbound += 1
            if sms.attrib.get("address", "").lower() == "absabank":
                endings.update(re.findall(r"XX(\d{3,6})\b", sms.attrib.get("body", "")))
    values = {
        "key.secret": existing.get("key.secret") or secrets.token_hex(32),
        "corpus.path": os.path.relpath(export, ROOT),
        "corpus.version": "1",
        "corpus.expected.total": str(total),
        "corpus.expected.inbound": str(inbound),
        # Filled in automatically where the messages make it obvious; edit by hand otherwise.
        "own.absa.account.ending": existing.get("own.absa.account.ending") or (endings.most_common(1)[0][0] if endings else ""),
        "own.airtel.number": existing.get("own.airtel.number", ""),
        "own.names": existing.get("own.names", ""),
    }
    with open(SETTINGS, "w", encoding="utf-8") as out:
        out.write("# Private. Ignored by Git. Never commit, paste or publish.\n")
        for k, v in values.items():
            out.write(f"{k}={v}\n")
    os.chmod(SETTINGS, 0o600)
    blanks = [k for k, v in values.items() if not v]
    print("Wrote private-settings.properties.")
    print("Still blank, fill in by hand:", ", ".join(blanks) if blanks else "nothing")

if __name__ == "__main__":
    main()
