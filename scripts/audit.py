#!/usr/bin/env python3
"""Keeps real financial data out of Git.

Two layers:

1. Generic checks, which run everywhere including CI. They need no private data:
   SMS export content (also when encoded or spread over lines), phone numbers
   that are not obviously made up, account endings, archive and database files,
   binary files that cannot be read, AI tool files and AI attribution lines.

2. Private checks, which run only where the owner's export and private settings
   exist. They look for the real transaction IDs, reference numbers, phone
   numbers, account endings, balances and people's names from that data.

It reads what Git records (the index, commits, tags), never the files on disk,
and it fails closed: anything it cannot read or understand is a failure.

  audit.py                     every tracked file, as held in the index
  audit.py --staged            only what is staged for the next commit
  audit.py --message FILE      a commit message
  audit.py --push              what is being pushed (reads the pre-push lines on stdin)
  audit.py --history [REVS]    every commit in a range, e.g. --all or origin/main..HEAD
  audit.py --self-test         prove both layers catch what they should

Findings name the commit, the file and the line, and the kind of value. The value
itself is never printed; a file or ref name that holds one is shown as <redacted>.

In this file only, a line ending in the marker "# audit:pattern" is skipped by the
generic checks, so that pattern definitions can describe what they look for. The
private checks still read every line.
"""
import base64
import os
import hashlib
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import threading
import xml.etree.ElementTree as ET
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SETTINGS = os.path.join(ROOT, "private-settings.properties")
ZERO = "0" * 40
SELF = "scripts/audit.py"
MARKER = "# audit:pattern"
FIXTURE_DIR = "core/src/test/resources/"   # made-up exports used as test fixtures

# Exact (full commit id, finding) pairs that are accepted. Kept empty: history is clean.
ACCEPTED: set = set()


def split_lines(text):
    """Splits on "\\n" only. str.splitlines() also splits on \\f, \\v, \\x1c-\\x1e,
    \\x85, U+2028 and U+2029, which would change line numbers and hide values."""
    return [line[:-1] if line.endswith("\r") else line for line in text.split("\n")]


def line_of(text, index):
    return text.count("\n", 0, index) + 1


def unique(items):
    seen, out = set(), []
    for item in items:
        if item not in seen:
            seen.add(item)
            out.append(item)
    return out


# ---------------------------------------------------------------- generic layer

KIND_EXPORT = "SMS export content"
KIND_BASE64 = "a long base64 run, which may be encoded data"
KIND_PHONE = "a phone number outside the made-up range 07000000xx"
KIND_ENDING = "an account ending other than XX0000 or XX9999"
KIND_AI = "an AI attribution line"
KIND_API_KEY = "an Anthropic API key (tests use sk-ant-api03-TESTKEY followed by zeros only)"

# Made-up values that tests and fixtures may use: 0700000000-0700000099 and the
# endings 0000 and 9999 (XX0000, ****9999, xx0000 ...).
FAKE_PHONE_TAIL = re.compile(r"7000000\d\d")  # audit:pattern
FAKE_ENDING_DIGITS = {"0000", "9999"}

# Digit groups joined by separators: spaces, dots, dashes, underscores, slashes and
# brackets, as in "+254 (0) 7xx xxx xxx".
DIGIT_RUN = re.compile(r"\d+(?:[\s._\-()/]+\d+)*")
DIGITS = re.compile(r"\d+")
PREFIXED_PHONE = re.compile(r"(?:2540?|0)[71]\d{8}")  # audit:pattern
BARE_PHONE = re.compile(r"(?:7\d|1[01])\d{7}")  # audit:pattern
PHONE_PREFIXES = {"254", "2540", "0"}
CODE_LITERAL = re.compile(r"\d{1,3}(?:_\d{3})+")  # audit:pattern
ENDING = re.compile(r"(?:\b[Xx]{2,}|\*{2,})[ \t\-]?(\d{3,10})(?!\d)")  # audit:pattern

# Anthropic API keys: "sk-ant-" then a kind and version such as api03, admin01 or oat01, a dash,
# and the secret (real ones are around a hundred characters of base64url). Twenty characters is
# far below any real key and far above the short made-up strings the key-shape tests refuse.
# The only key-shaped string allowed is the tests' placeholder: TESTKEY and zeros, nothing else.
API_KEY = re.compile(r"sk-ant-[a-z0-9]+-[A-Za-z0-9_-]{20,}")  # audit:pattern
API_KEY_PLACEHOLDER = re.compile(r"sk-ant-[a-z0-9]+-TESTKEY0+")  # audit:pattern

EXPORT_PATTERNS = [
    re.compile(r"<sms\b[^>]*\baddress\s*=", re.I | re.S),
    re.compile(r"<smses\b[^>]*\bcount\s*=", re.I | re.S),
    re.compile(r"<mms\b[^>]*\baddress\s*=", re.I | re.S),
    re.compile(r'"address"\s*:\s*"[^"]*"\s*,\s*"body"\s*:', re.I),
    re.compile(r'"body"\s*:\s*"[^"]*"\s*,\s*"address"\s*:', re.I),
]
BASE64_RUN = re.compile(r"[A-Za-z0-9+/_\-]{200,}")
BASE64_BLOCK = re.compile(r"(?:^[ \t]*[A-Za-z0-9+/]{40,}={0,2}[ \t]*\r?\n){5,}", re.M)

BLOCKED_EXTENSIONS = (
    ".zip", ".gz", ".tgz", ".tar", ".7z", ".rar", ".bz2", ".xz", ".zst", ".zstd",
    ".br", ".lz4", ".lz", ".lzma", ".lzo", ".z", ".sz", ".cab", ".cpio", ".iso", ".dmg",
    ".db", ".sqlite", ".sqlite3", ".db-wal", ".db-shm", ".sqlite-wal", ".sqlite-shm",
    ".sql", ".dump", ".mdb", ".accdb", ".realm", ".ab", ".bak",
    ".pdf", ".csv", ".tsv", ".xls", ".xlsx", ".ods", ".numbers", ".parquet",
    ".mbox", ".eml", ".vcf",
    ".jks", ".keystore", ".p12", ".pem", ".key",
    ".apk", ".aab", ".aar", ".jar", ".war", ".dex", ".hprof", ".log",
)
AI_FILES = {"claude.md", "claude.local.md", "agents.md", "gemini.md", ".cursorrules",
            ".windsurfrules", "copilot-instructions.md"}
AI_FOLDERS = {".claude", ".cursor", ".windsurf", ".aider"}

AI_NAMES = (r"\b(?:claude|anthropic|chatgpt|openai|gpt-?\d\w*|copilot|gemini|bard|cursor|codex|"
            r"codeium|windsurf|tabnine|devin|aider|cody|sourcegraph|codewhisperer|amazon q|grok|"
            r"x\.ai|deepseek|mistral|llama|perplexity|qwen|ai|llm)\b")
ATTRIBUTION = re.compile(r"^\W*(?:co-authored-by|assisted-by|generated-by|helped-by)\s*:.*" + AI_NAMES, re.I)
GENERATED = re.compile(r"\bgenerated\s+(?:with|by|using)\b.*" + AI_NAMES, re.I)

# Binary files that are meant to be in the repository, and what they must start with.
ALLOWED_RES = re.compile(r"^[^/]+/src/[^/]+/res/.+\.(png|webp|jpg|jpeg)$")
WRAPPER_JAR = "gradle/wrapper/gradle-wrapper.jar"
# Bundled fonts: a font file can carry any bytes, so only these exact upstream files, byte for
# byte (SHA-256 of the file in google/fonts, see third_party/fonts/), may be tracked, and only
# under app/src/main/res/font/. Any other .ttf or .otf is unreadable binary and fails.
FONT_PATH = re.compile(r"^app/src/main/res/font/[a-z0-9_]+\.ttf$")
ALLOWED_FONTS = {
    # SpaceGrotesk[wght].ttf, google/fonts ofl/spacegrotesk (SIL OFL 1.1), upstream
    # floriankarsten/space-grotesk at commit 03507d024a01282884232081fc6011c09ff4e849
    "acad6de1fc93436f5c0f1f4137751ef04f1aea3063e7036535970ffcfbd79f72",
}
MAGIC = {
    "png": lambda d: d.startswith(b"\x89PNG\r\n\x1a\n"),
    "webp": lambda d: d[:4] == b"RIFF" and d[8:12] == b"WEBP",
    "jpg": lambda d: d.startswith(b"\xff\xd8\xff"),
    "jpeg": lambda d: d.startswith(b"\xff\xd8\xff"),
    "jar": lambda d: d.startswith(b"PK\x03\x04"),
}
PLAUSIBLE = re.compile("[\t\n\r\x20-ɏ]")
CONTROL = re.compile("[\x00-\x08\x0e-\x1f\x7f]")


def phone_tails(line):
    """Yields the last nine digits of every phone-number-shaped value in a line.

    Separators between digits are ignored, a value must start and end on a digit
    group boundary (so 1800000000000 is not a phone number), a letter may come right
    before a 0- or 254-prefixed number, and a bare nine-digit 7xx/10x/11x number counts
    unless it is glued to a word or is a round number like 100_000_000."""
    for run in DIGIT_RUN.finditer(line):
        if run.end() - run.start() < 9:
            continue  # fewer than nine characters cannot hold nine digits
        groups = DIGITS.findall(run.group())
        before = line[run.start() - 1] if run.start() else ""
        # 100_000_100 is a number written in code, not a phone number. Only bare
        # numbers get this exemption; a 0- or 254-prefixed number is always checked.
        after = line[run.end()] if run.end() < len(line) else ""
        code_literal = bool(CODE_LITERAL.fullmatch(run.group())) and (
            len(groups) >= 4 or after in "Ll" and after != ""
            or len(set("".join(groups)[2:])) <= 2)
        # A 0- or 254-prefixed number may start at any group: a date, count or list
        # number often comes first. A bare nine-digit number may only start where the
        # run starts, right after a country or trunk prefix, or right after another
        # number ends; otherwise the middle of 1_799_999_990_000 would count.
        starts = {0}
        for i in range(len(groups)):
            free = i in starts
            if free:
                for k in range(i + 1, min(i + 3, len(groups)) + 1):
                    if "".join(groups[i:k]) in PHONE_PREFIXES:
                        starts.add(k)
            if groups[i][0] not in "0127":
                continue  # every phone shape starts with 0, 254, 7, 10 or 11
            digits = ""
            for j in range(i, len(groups)):
                digits += groups[j]
                if len(digits) > 13:
                    break
                if PREFIXED_PHONE.fullmatch(digits):
                    starts.add(j + 1)
                    yield digits[-9:]
                elif (free and not code_literal and BARE_PHONE.fullmatch(digits) and len(set(digits[2:])) > 1
                      and (i > 0 or not (before.isalnum() or before == "_"))):
                    starts.add(j + 1)
                    yield digits


def line_kinds(line):
    kinds = []
    if any(not FAKE_PHONE_TAIL.fullmatch(tail) for tail in phone_tails(line)):
        kinds.append(KIND_PHONE)
    if any(m.group(1) not in FAKE_ENDING_DIGITS for m in ENDING.finditer(line)):
        kinds.append(KIND_ENDING)
    if any(not API_KEY_PLACEHOLDER.fullmatch(m.group()) for m in API_KEY.finditer(line)):
        kinds.append(KIND_API_KEY)
    return kinds


def encoded(run):
    return re.search("[A-Z]", run) and re.search("[a-z]", run) and re.search("[0-9]", run)


def text_kinds(path, text):
    """Findings that need the whole text: exports spread over lines, base64 data."""
    if not path.startswith(FIXTURE_DIR):
        for pattern in EXPORT_PATTERNS:
            for match in pattern.finditer(text):
                yield line_of(text, match.start()), KIND_EXPORT
    for pattern in (BASE64_RUN, BASE64_BLOCK):
        for match in pattern.finditer(text):
            if encoded(match.group()):
                yield line_of(text, match.start()), KIND_BASE64


def generic_findings(path, text):
    """Yields (line number, kind) for content that looks like real data."""
    lines = split_lines(text)
    marked = set()
    if path == SELF:
        marked = {n for n, line in enumerate(lines, 1) if line.rstrip().endswith(MARKER)}
    for number, line in enumerate(lines, 1):
        if number not in marked:
            for kind in line_kinds(line):
                yield number, kind
    for number, kind in text_kinds(path, text):
        if number not in marked:
            yield number, kind


def path_rules(path):
    lowered = path.lower()
    parts = lowered.split("/")
    base = parts[-1]
    if lowered.startswith("docs/private/") or "/docs/private/" in lowered:
        yield "is inside the private folder"
    if lowered.endswith(BLOCKED_EXTENSIONS) and path != WRAPPER_JAR:
        yield "is a kind of file that must not be tracked (archive, database, statement, key or build output)"
    if base.startswith("private-settings") or base.startswith("private-notes"):
        yield "is a private settings or notes file"
    if base in AI_FILES or any(part in AI_FOLDERS for part in parts[:-1]):
        yield "is an AI tool's instruction file or folder"


def plausible(text):
    return not text or len(PLAUSIBLE.findall(text)) >= 0.9 * len(text)


def decode(path, data):
    """Returns (text, problem). text is None with no problem for a verified image or
    the Gradle wrapper. Unreadable content is a problem, never a silent skip."""
    if FONT_PATH.match(path):
        if data[:4] == b"\x00\x01\x00\x00" and hashlib.sha256(data).hexdigest() in ALLOWED_FONTS:
            return None, None
        return None, "is a font file that is not one of the pinned upstream fonts"
    kind = "jar" if path == WRAPPER_JAR else None
    match = ALLOWED_RES.match(path)
    if match:
        kind = match.group(1)
    if kind:
        if MAGIC[kind](data):
            return None, None
        return None, f"is not a real {kind} file"
    if data.startswith(b"\xff\xfe") or data.startswith(b"\xfe\xff"):
        try:
            text = data.decode("utf-16")
        except UnicodeDecodeError:
            return None, "is a binary file that cannot be checked"
        if "\x00" in text or not plausible(text):
            return None, "is a binary file that cannot be checked"
        return text, None
    if b"\x00" in data:
        for encoding in ("utf-16-le", "utf-16-be"):
            try:
                text = data.decode(encoding)
            except UnicodeDecodeError:
                continue
            if "\x00" not in text and plausible(text):
                return text, None
        return None, "is a binary file that cannot be checked"
    try:
        text = data.decode("utf-8-sig")
    except UnicodeDecodeError:
        return None, "is not UTF-8 text (or is binary) and cannot be checked"
    if len(CONTROL.findall(text)) > 0.1 * len(text):
        return None, "is a binary file that cannot be checked"
    return text, None


# ---------------------------------------------------------------- private layer

GENERIC_NAMES = {
    "lipa na mpesa via airtel money", "kenya power and lighting co ltd",
    "equity paybill account", "airtel networks kenya ltd", "airtel money",
}
NAME_CONTEXTS = [
    re.compile(r"sent to (.+?) \d{9,12} on "),
    re.compile(r"received Ksh ?[\d,.]+ from (.+?) on "),
    re.compile(r"sent to (.+?) A/C"),
    re.compile(r"received from (?:Mr\.?|Mrs\.?|Ms\.?|Dr\.?)? ?(.+?) into "),
    re.compile(r"Recipient: ?\d+-(.+?)\s*$"),
    re.compile(r"^Dear ([A-Z][A-Za-z]+),"),
]
LONG_TOKEN = re.compile(r"\b[A-Z0-9]{8,}\b")
CURRENCY_AMOUNT = re.compile(r"(?:KES|KSH|USD|EUR|GBP)\d{1,6}")  # amount-sized only; longer stays an ID
LONG_DIGITS = re.compile(r"(?<!\d)\d{7,}(?!\d)")
BALANCE = re.compile(r"(?:Bal: ?|balance is )(?:Ksh|KES) ?([\d,]+\.\d{2})", re.I)
WORDS = re.compile(r"[a-z0-9]+")
SQUEEZE = re.compile(r"(?<=\d)[\s._\-()/]+(?=\d)")
NOT_DIGIT = re.compile(r"\D")
# Words that are public already: the project's own name and site.
PUBLIC_WORDS = {"themis", "godwill", "codes", "godwillcodes", "customer"}
OWNER_NAME = "name of the owner"
INSTITUTION_WORDS = {"bank", "absa", "equity", "kcb", "ncba", "stanbic", "coop", "sacco", "airtel",
                     "safaricom", "mpesa", "pesalink", "kplc", "ltd", "limited", "plc", "paybill",
                     "kenya", "power", "lighting", "co", "company", "networks", "network", "account",
                     "money", "wallet", "services", "service", "group", "disbursement", "via", "lipa",
                     "na", "and", "of", "the"}
IGNORED_PRIVATE_FILES = {".DS_Store"}


class PrivateDataError(Exception):
    pass


def words(text):
    return " ".join(WORDS.findall(text.lower()))


class PrivateValues:
    """Everything from the real data that must never be published."""

    def __init__(self):
        self.exact = {}    # lower-case token -> kind, matched with letter/digit boundaries
        self.names = {}    # normalised words -> kind, matched on normalised lines
        self.phones = {}   # last nine digits -> kind, matched on the digits of a line
        self.endings = {}  # digits after XX or **** -> kind
        self.compiled = False

    def add_exact(self, token, kind, minimum=7):
        token = SQUEEZE.sub("", token.strip().lower())  # lines are squeezed the same way
        if len(token) >= minimum:
            self.exact.setdefault(token, kind)
            self.compiled = False

    def add_phone(self, number, kind):
        digits = NOT_DIGIT.sub("", number)
        if len(digits) >= 9:
            self.phones.setdefault(digits[-9:], kind)
            self.compiled = False

    def add_ending(self, digits, kind):
        digits = NOT_DIGIT.sub("", digits)
        if len(digits) >= 3:
            self.endings.setdefault(digits, kind)

    def add_name(self, name, kind):
        normalised = words(name)
        if not normalised or normalised in GENERIC_NAMES or normalised in PUBLIC_WORDS:
            return
        parts = normalised.split()
        personal = [p for p in parts if p not in INSTITUTION_WORDS]
        if not personal:
            return  # a bank, wallet or utility name is public, not a person
        if kind != OWNER_NAME:
            # Drop the public words and keep any person's name captured alongside them.
            parts = personal
            normalised = " ".join(parts)
            if normalised in PUBLIC_WORDS or normalised in GENERIC_NAMES:
                return
        else:
            # The owner's own names are kept exactly as given, with every pair that
            # includes a personal word.
            for first, second in zip(parts, parts[1:]):
                if first in INSTITUTION_WORDS and second in INSTITUTION_WORDS:
                    continue
                self.names.setdefault(first + " " + second, kind)
            self.names.setdefault(normalised, kind)
            self.compiled = False
            return
        if len(parts) >= 2 or len(normalised) >= 5:
            self.names.setdefault(normalised, kind)
        # Any two neighbouring words of a longer name are enough to identify someone.
        for first, second in zip(parts, parts[1:]):
            if len(first) + len(second) >= 7:
                self.names.setdefault(first + " " + second, kind)
        self.compiled = False

    def empty(self):
        return not (self.exact or self.names or self.phones or self.endings)

    def compile(self):
        def alternation(tokens, left=r"(?<![a-z0-9])", right=r"(?![a-z0-9])"):
            if not tokens:
                return None
            body = "|".join(re.escape(t) for t in sorted(tokens, key=len, reverse=True))
            return re.compile(left + "(?:" + body + ")" + right)
        self.exact_re = alternation(self.exact)
        self.names_re = alternation(self.names)
        self.phones_re = alternation(self.phones, "", "")
        self.compiled = True

    def findings(self, text):
        if not self.compiled:
            self.compile()
        for number, line in enumerate(split_lines(text), 1):
            if self.exact_re:
                match = self.exact_re.search(SQUEEZE.sub("", line.lower()))
                if match:
                    yield number, "a real " + self.exact[match.group(0)]
            if self.phones_re:
                match = self.phones_re.search(NOT_DIGIT.sub("", line))
                if match:
                    yield number, "a real " + self.phones[match.group(0)]
            for match in ENDING.finditer(line):
                if match.group(1) in self.endings:
                    yield number, "a real " + self.endings[match.group(1)]
                    break
            if self.names_re:
                match = self.names_re.search(words(line))
                if match:
                    yield number, "a real " + self.names[match.group(0)]


def add_export(values, root):
    """Reads an SMS Backup & Restore export (<smses> of <sms> and <mms>)."""
    if root.tag != "smses":
        raise PrivateDataError("docs/private holds an XML file that is not an SMS export")
    for message in root:
        addresses = [message.attrib.get("address", "")]
        bodies = [message.attrib.get("body", "")]
        if message.tag == "mms":
            addresses += [a.attrib.get("address", "") for a in message.iter("addr")]
            bodies += [p.attrib.get("text", "") for p in message.iter("part")]
        for address in addresses:
            values.add_phone(address, "phone number")
        for body in bodies:
            for token in LONG_TOKEN.findall(body):
                # "KES50000" is an amount printed without a space, not an ID. Amounts
                # are not private on their own and would collide with made-up figures.
                if CURRENCY_AMOUNT.fullmatch(token):
                    continue
                if any(c.isdigit() for c in token) and any(c.isalpha() for c in token):
                    values.add_exact(token, "transaction ID or reference")
            for token in LONG_DIGITS.findall(body):
                values.add_exact(token, "reference or account number")
            for line in split_lines(body):
                for tail in phone_tails(line):
                    values.add_phone(tail, "phone number")
                for match in ENDING.finditer(line):
                    values.add_ending(match.group(1), "account ending")
            for token in BALANCE.findall(body):
                if len(NOT_DIGIT.sub("", token)) >= 6:
                    values.add_exact(token, "balance")
                    values.add_exact(token.replace(",", ""), "balance")
            for pattern in NAME_CONTEXTS:
                for name in pattern.findall(body):
                    values.add_name(name, "person's name")


def parse_properties(text):
    """Returns [(key, value)] with java.util.Properties rules: key=value, key: value
    and key value; # and ! comments; backslash continuation lines; escapes."""
    def unescape(s):
        out, i = [], 0
        while i < len(s):
            c = s[i]
            if c == "\\" and i + 1 < len(s):
                n = s[i + 1]
                if n == "u" and re.fullmatch(r"[0-9a-fA-F]{4}", s[i + 2:i + 6] or ""):
                    out.append(chr(int(s[i + 2:i + 6], 16)))
                    i += 6
                    continue
                out.append({"t": "\t", "n": "\n", "r": "\r", "f": "\f"}.get(n, n))
                i += 2
                continue
            out.append(c)
            i += 1
        return "".join(out)

    def continues(line):
        return (len(line) - len(line.rstrip("\\"))) % 2 == 1

    entries, lines, i = [], split_lines(text), 0
    while i < len(lines):
        line = lines[i].lstrip(" \t\f")
        i += 1
        if not line or line[0] in "#!":
            continue
        while continues(line) and i < len(lines):
            line = line[:-1] + lines[i].lstrip(" \t\f")
            i += 1
        if continues(line):
            line = line[:-1]
        j = 0
        while j < len(line) and line[j] not in "=: \t\f":
            j += 2 if line[j] == "\\" else 1
        key, rest = line[:j], line[j:].lstrip(" \t\f")
        if rest[:1] in ("=", ":"):
            rest = rest[1:].lstrip(" \t\f")
        entries.append((unescape(key), unescape(rest)))
    return entries


def add_settings(values, text):
    for key, value in parse_properties(text):
        value = value.strip()
        if not value or key.startswith("corpus."):
            continue
        if key == "own.names":
            for name in value.split(","):
                values.add_name(name, "name of the owner")
        elif key == "own.airtel.number":
            values.add_phone(value, "phone number of the owner")
        elif key == "own.absa.account.ending":
            values.add_ending(value, "account ending of the owner")
        else:
            values.add_exact(value, "private setting", minimum=6)


def collect(root=ROOT):
    values = PrivateValues()
    folder = os.path.join(root, "docs", "private")
    for directory, subfolders, files in os.walk(folder):
        subfolders.sort()
        for name in sorted(files):
            if name in IGNORED_PRIVATE_FILES:
                continue
            extension = os.path.splitext(name)[1].lower()
            if extension != ".xml":
                kind = f"a {extension} file" if extension else "a file with no extension"
                raise PrivateDataError(f"docs/private holds {kind}, which is not an SMS export the audit understands")
            add_export(values, ET.parse(os.path.join(directory, name)).getroot())
    settings = os.path.join(root, os.path.basename(SETTINGS))
    if os.path.exists(settings):
        with open(settings, encoding="utf-8") as source:
            add_settings(values, source.read())
    values.compile()
    return values


# ---------------------------------------------------------------- reading Git

class GitError(Exception):
    pass


class Git:
    def __init__(self, repo, env=None):
        self.repo, self.env, self.proc = repo, env, None

    def run(self, *args, input=None):
        result = subprocess.run(["git", "-C", self.repo, *args], input=input,
                                capture_output=True, env=self.env)
        if result.returncode != 0:
            raise GitError("git " + args[0] + " failed")
        return result.stdout

    def read(self, sha):
        """Returns (type, content) of an object, or (None, None) when it is missing."""
        return next(self.read_many([sha]))

    def read_many(self, shas):
        """Yields (type, content) for each object, in order, through one long-running
        git cat-file --batch. A thread writes the requests while this reads."""
        if self.proc is None:
            self.proc = subprocess.Popen(["git", "-C", self.repo, "cat-file", "--batch"],
                                         stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                         stderr=subprocess.DEVNULL, env=self.env)
        shas = list(shas)
        failed = []

        def write():
            try:
                self.proc.stdin.write(b"".join(sha.encode() + b"\n" for sha in shas))
                self.proc.stdin.flush()
            except OSError:
                failed.append(True)
        writer = threading.Thread(target=write, daemon=True)
        writer.start()
        for _ in shas:
            yield self._response()
        writer.join()
        if failed:
            raise GitError("git cat-file failed")

    def _response(self):
        header = self.proc.stdout.readline().split()
        if len(header) == 2 and header[1] == b"missing":
            return None, None
        if len(header) != 3:
            raise GitError("git cat-file failed")
        size = int(header[2])
        data = self.proc.stdout.read(size)
        self.proc.stdout.read(1)
        if len(data) != size:
            raise GitError("git cat-file failed")
        return header[1].decode(), data

    def close(self):
        if self.proc is not None:
            self.proc.stdin.close()
            self.proc.wait()
            self.proc = None


def decode_path(raw):
    try:
        return raw.decode("utf-8"), True
    except UnicodeDecodeError:
        return raw.decode("utf-8", errors="replace"), False


def parse_raw(data):
    """Parses -z raw diff output. Yields (commit or None, mode, sha, path, utf8)."""
    tokens = data.split(b"\x00")
    commit, i = None, 0
    while i < len(tokens):
        token = tokens[i]
        if token.startswith(b":"):
            meta = token[1:].split(b" ")
            path, ok = decode_path(tokens[i + 1])
            yield commit, meta[1].decode(), meta[3].decode(), path, ok
            i += 2
        else:
            if token:
                commit = token.decode().split()[0]
            i += 1


def parse_entries(data):
    """Parses ls-files -s -z and ls-tree -r -z output. Yields (mode, sha, path, utf8)."""
    for record in data.split(b"\x00"):
        if record:
            meta, raw = record.split(b"\t", 1)
            fields = meta.split(b" ")
            sha = fields[1] if len(fields[1]) >= 40 else fields[2]
            path, ok = decode_path(raw)
            yield fields[0].decode(), sha.decode(), path, ok


def parse_object(data):
    """Splits a commit or tag object into (headers {name: [values]}, message bytes)."""
    head, _, message = data.partition(b"\n\n")
    headers = {}
    for line in head.split(b"\n"):
        if line[:1] == b" " or b" " not in line:
            continue  # continuation of a signature
        name, value = line.split(b" ", 1)
        headers.setdefault(name.decode(), []).append(value)
    return headers, message


def identity(value):
    """'Name <email> 1700000000 +0300' -> 'Name <email>'."""
    text = value.decode("utf-8", errors="replace")
    end = text.rfind(">")
    return text[:end + 1] if end >= 0 else text


class Report:
    def __init__(self, private):
        self.private = private
        self.problems = []
        self.accepted = 0
        self.cache = {}

    def add(self, commit, where, text):
        if commit and (commit, text) in ACCEPTED:
            self.accepted += 1
            return
        self.problems.append(where + text)

    # -- what a piece of text contains

    def label_kinds(self, text):
        kinds = []
        for line in split_lines(text):
            kinds += line_kinds(line)
        if self.private is not None:
            kinds += [kind for _, kind in self.private.findings(text)]
        return unique(kinds)

    def content_kinds(self, path, text):
        found = list(generic_findings(path, text))
        if self.private is not None:
            found += list(self.private.findings(text))
        return sorted(unique(found))

    def display(self, name, kinds=None):
        """A file or ref name for output, with any part that holds a value redacted."""
        if not (self.label_kinds(name) if kinds is None else kinds):
            return name
        shown = "/".join("<redacted>" if self.label_kinds(part) else part for part in name.split("/"))
        return "<redacted name>" if self.label_kinds(shown) else shown

    # -- problems, as text after the location prefix

    def path_problems(self, path, utf8=True):
        kinds = self.label_kinds(path)
        shown = self.display(path, kinds)
        out = [f"{shown}: {problem}" for problem in path_rules(path)]
        out += [f"{shown}: its name contains {kind}" for kind in kinds]
        if not utf8:
            out.append(f"{shown}: its name is not UTF-8 and cannot be checked")
        return shown, out

    def entry_problems(self, path, mode, utf8, kind, data):
        shown, out = self.path_problems(path, utf8)
        if mode == "160000":
            out.append(f"{shown}: is a submodule, whose contents cannot be checked")
        elif mode not in ("100644", "100755", "120000"):
            out.append(f"{shown}: has an unexpected file mode")
        else:
            if kind != "blob":
                raise GitError("a file's content could not be read")
            text, problem = decode(path, data)
            if problem:
                out.append(f"{shown}: {problem}")
            elif text is not None:
                out += [f"{shown}:{n}: contains {k}" for n, k in self.content_kinds(path, text)]
        return out

    def message_problems(self, label, data):
        text, problem = decode("(message)", data)
        if problem or text is None:
            return [f"{label}: is not text and cannot be checked"]
        out = [f"{label}:{n}: contains {KIND_AI}" for n, line in enumerate(split_lines(text), 1)
               if ATTRIBUTION.search(line) or GENERATED.search(line)]
        out += [f"{label}:{n}: contains {k}" for n, k in self.content_kinds("(message)", text)]
        return out

    def label_problems(self, label, text):
        return [f"{label}: contains {kind}" for kind in self.label_kinds(text)]

    # -- objects

    def check_entries(self, git, items):
        """items: (commit or None, where, path, mode, sha, utf8). Each distinct file
        version is read and checked once, however many times it appears."""
        items = [item for item in items if item[4] != ZERO]  # intent-to-add: nothing recorded
        todo = unique((path, mode, sha, ok) for _, _, path, mode, sha, ok in items
                      if (path, mode, sha) not in self.cache)
        readable = [entry for entry in todo if entry[1] in ("100644", "100755", "120000")]
        contents = git.read_many(sha for _, _, sha, _ in readable)
        for path, mode, sha, ok in todo:
            kind, data = next(contents) if mode in ("100644", "100755", "120000") else (None, None)
            self.cache[(path, mode, sha)] = self.entry_problems(path, mode, ok, kind, data)
        for _ in contents:
            pass
        for commit, where, path, mode, sha, ok in items:
            for text in self.cache[(path, mode, sha)]:
                self.add(commit, where, text)

    def check_commit_object(self, sha, kind, data):
        if kind != "commit":
            raise GitError("a commit could not be read")
        headers, message = parse_object(data)
        where = f"commit {sha[:8]} "
        for role in ("author", "committer"):
            for value in headers.get(role, []):
                for text in self.label_problems(role, identity(value)):
                    self.add(sha, where, text)
        for text in self.message_problems("message", message):
            self.add(sha, where, text)


def scan_index(report, git, staged):
    if staged:
        try:
            git.run("rev-parse", "--verify", "-q", "HEAD^{commit}")
            base = "HEAD"
        except GitError:
            base = git.run("hash-object", "-t", "tree", "--stdin", input=b"").decode().strip()
        raw = git.run("diff-index", "--cached", "--raw", "-z", "--no-renames", "--no-abbrev",
                      "--diff-filter=d", base)
        entries = [(mode, sha, path, ok) for _, mode, sha, path, ok in parse_raw(raw)]
    else:
        entries = list(parse_entries(git.run("ls-files", "-s", "-z")))
    report.check_entries(git, [(None, "", path, mode, sha, ok) for mode, sha, path, ok in entries])


def scan_tree(report, git, commit):
    entries = parse_entries(git.run("ls-tree", "-r", "-z", commit))
    report.check_entries(git, [(None, f"tree of {commit[:8]} ", path, mode, sha, ok)
                               for mode, sha, path, ok in entries])


def scan_commits(report, git, revisions):
    """Checks each commit in a range on its own: every file it adds or changes, with
    its real path, and its message, author and committer."""
    commits = git.run("rev-list", *revisions).decode().split()
    if not commits:
        return
    for sha, (kind, data) in zip(commits, git.read_many(commits)):
        report.check_commit_object(sha, kind, data)
    raw = git.run("diff-tree", "--stdin", "-r", "-m", "--root", "--no-renames", "--no-abbrev",
                  "--diff-filter=ACMRT", "-z", input=("\n".join(commits) + "\n").encode())
    report.check_entries(git, [(commit, f"commit {commit[:8]} ", path, mode, sha, ok)
                               for commit, mode, sha, path, ok in parse_raw(raw)])


def scan_push(report, git, lines):
    tips = []
    for line in lines:
        parts = line.split()
        if not parts:
            continue
        if len(parts) != 4:
            raise ValueError("unexpected pre-push line")
        local_ref, local_sha, remote_ref, remote_sha = parts
        if set(local_sha) == {"0"}:
            continue  # deleting a ref publishes nothing
        for label, ref in (("local ref", local_ref), ("remote ref", remote_ref)):
            for text in report.label_problems(f"{label} {report.display(ref)}", ref):
                report.add(None, "", text)
        target, kind = local_sha, None
        for _ in range(20):  # a tag can point at another tag
            kind, data = git.read(target)
            if kind != "tag":
                break
            headers, message = parse_object(data)
            tag = (headers.get("tag") or [b""])[0].decode("utf-8", errors="replace")
            where = f"tag {report.display(tag)} ({target[:8]}) "
            for text in report.label_problems("name", tag):
                report.add(target, where, text)
            for value in headers.get("tagger", []):
                for text in report.label_problems("tagger", identity(value)):
                    report.add(target, where, text)
            for text in report.message_problems("message", message):
                report.add(target, where, text)
            target = headers["object"][0].decode()
        if kind == "commit":
            exclude = ["--not", "--remotes"]
            if set(remote_sha) != {"0"} and git.read(remote_sha)[0] == "commit":
                exclude.append(remote_sha)
            scan_commits(report, git, [target] + exclude)
            tips.append(target)
        elif kind == "tree":
            scan_tree(report, git, target)
        elif kind == "blob":
            report.check_entries(git, [(None, f"pushed blob {target[:8]} ", "(blob)", "100644", target, True)])
        else:
            raise GitError("a pushed object could not be read")
    for tip in unique(tips):
        scan_tree(report, git, tip)


# ---------------------------------------------------------------- self-test

def isolated_env():
    env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
    env.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull, LC_ALL="C")
    return env


class Scratch:
    """A throwaway repository for the self-test, isolated from the user's Git config."""

    def __init__(self):
        self.dir = tempfile.mkdtemp(prefix="audit-self-test-")
        self.env = isolated_env()
        self.git("init", "-q")
        for key, value in (("user.name", "Example Person"), ("user.email", "person@example.com"),
                           ("core.hooksPath", os.devnull), ("commit.gpgsign", "false"),
                           ("tag.gpgsign", "false"), ("core.autocrlf", "false")):
            self.git("config", key, value)
        self.repo = Git(self.dir, self.env)

    def git(self, *args, extra=None):
        env = dict(self.env, **(extra or {}))
        result = subprocess.run(["git", "-C", self.dir, *args], capture_output=True, env=env)
        if result.returncode != 0:
            raise GitError("self-test git " + args[0] + " failed")
        return result.stdout.decode().strip()

    def write(self, path, data):
        full = os.path.join(self.dir, path)
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "wb") as out:
            out.write(data if isinstance(data, bytes) else data.encode())

    def commit(self, *messages, extra=None):
        args = ["commit", "-q", "--allow-empty"]
        for message in messages:
            args += ["-m", message]
        self.git(*args, extra=extra)
        return self.git("rev-parse", "HEAD")

    def close(self):
        self.repo.close()
        shutil.rmtree(self.dir, ignore_errors=True)


def tiny_png():
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 1, 1, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(b"\x00\x00\x00\x00\x00")) + chunk(b"IEND", b""))


def self_test(private):
    failures = []

    def expect(label, found, should_find=True):
        if bool(found) != should_find:
            failures.append(label)

    def generic(text, path="example.kt"):
        return list(generic_findings(path, text))

    # Samples are built at run time so that none of them appears in this file.
    phone = "".join(["07", "12", "345", "678"])
    tail = phone[1:]
    ending = "".join(["XX", "43", "21"])
    export = "".join(["<", "sms protocol=\"0\" address=\"", phone, "\" body=\"made up\" />"])

    # 12a: phone numbers in every shape
    for label, text in [
        ("phone with spaces", " ".join(["call", phone[:4], phone[4:7], phone[7:], "now"])),
        ("phone with country code", "+254" + tail),
        ("phone with dots", "call " + ".".join([phone[:4], phone[4:7], phone[7:]])),
        ("phone with double spaces", "  ".join([phone[:4], phone[4:7]]) + " " + phone[7:]),
        ("phone with +254 (0)", " ".join(["+254", "(0)", tail[:3], tail[3:6], tail[6:]])),
        ("phone with underscores", "_".join([phone[:4], phone[4:7], phone[7:]])),
        ("bare nine-digit phone", "x = " + tail),
        ("phone after a letter", "id" + phone),
        ("phone in a longer run", " ".join([phone[:4], phone[4:7], phone[7:], "2024"])),
        ("phone after a reference number", "ref 12 " + phone),
        ("phone after a date", "1/1/26 " + phone),
        ("phone after a list number", "1. " + " ".join([phone[:4], phone[4:7], phone[7:]])),
        ("254 phone after a count", "3 254" + tail),
        ("two phones joined by a slash", phone + " / " + phone[:-1] + "9"),
        ("prefixed phone written like a code literal", "_".join([phone[:1], phone[1:4], phone[4:7], phone[7:]])),
        ("bare phone written as a code literal", "val x = " + "_".join([tail[:3], tail[3:6], tail[6:]])),
    ]:
        expect("12a " + label, generic(text))
    expect("12a made-up phone numbers pass", generic("0700000012 and +254700000099 and 700000000"), False)
    for label, text in [("ordinary code", "val total = 1_800_000_000_000L // 12345678"),
                        ("millisecond timestamp", "val t = 1800000000000L"),
                        ("round number", "val cap = 100_000_000"),
                        ("version and date", "version 1.10.2 on 2026-11-30, id 33608094"),
                        ("grouped millisecond timestamp", "val sentAt = 1_" + tail[:3] + "_999_990_000L"),
                        ("amount written as a code literal", "say(" + "_".join(["100", "000", "100"]) + ")")]:
        expect("12a " + label + " passes", generic(text), False)

    # 13: account endings
    for sample in ["****" + "1234", "XXXX" + "1234", "xx" + "1234", "XX" + "12345678", "XX " + "1234", ending]:
        expect("13 account ending " + sample[:2], generic("Account " + sample))
    expect("13 made-up endings pass", generic("XX0000 ****0000 xx9999 ****9999"), False)

    # 29: Anthropic API keys, built at run time so none appears in this file; the test placeholder passes
    secret = "".join(["Ab3", "x_Q9", "-zz7", "K0p2", "Lm4n", "R8s6", "Tu1v"]) * 3
    real_key = "-".join(["sk", "ant", "api03", secret])
    for label, text in [
        ("api key in code", 'val key = "' + real_key + '"'),
        ("api key in prose", "my key is " + real_key + " thanks"),
        ("admin key", "-".join(["sk", "ant", "admin01", secret])),
        ("oauth token", "-".join(["sk", "ant", "oat01", secret])),
        ("api key glued to text", "x=" + real_key + "AA"),
        ("placeholder with a real tail", "-".join(["sk", "ant", "api03", "TESTKEY" + "0" * 30 + secret])),
        ("placeholder letters only", "-".join(["sk", "ant", "api03", "TESTKEY" + "A" * 30])),
    ]:
        expect("29 " + label, generic(text))
    placeholder = "-".join(["sk", "ant", "api03", "TESTKEY" + "0" * 36])
    expect("29 test placeholder passes", generic('private val key = "' + placeholder + '"'), False)
    expect("29 placeholder before a non-key character passes", generic('"' + "-".join(["sk", "ant", "api03", "TESTKEY" + "0" * 14]) + 'é"'), False)
    for text in ["keys start with sk-ant- and have no spaces", '"sk-ant-short"', '"sk-ant-api03-TEST KEY 0000000000000000"',
                 'const val PREFIX = "sk-ant-"', '("sk-ant-" + "0".repeat(512))']:
        expect("29 key-shape prose passes: " + text[:24], generic(text), False)
    expect("29 api key in a commit message", Report(None).message_problems("m", ("Add key " + real_key + "\n").encode()))

    # 4: only "\n" separates lines
    expect("4 split on newline only", split_lines("a\fb\x85c d\r\ne") == ["a\fb\x85c d", "e"])
    for separator in ("\f", "\v", "\x1c", "\x85", " ", " "):
        expect("4 value after a line separator", generic("val note = \"x" + separator + "-" + phone + "\""))

    # 15: exports across lines, encoded, and allowed fixtures
    expect("15 export XML", generic(export.replace(phone, "Bank")))
    expect("15 multi-line export XML", generic(export.replace(" address", "\n    address").replace(phone, "Bank")))
    expect("15 export XML allowed in fixtures", generic(export.replace(phone, "Bank"), FIXTURE_DIR + "x.xml"), False)
    expect("15 export JSON", generic('{"address":"Bank",\n "body":"made up"}'))
    encoded_export = base64.b64encode((export * 10).encode()).decode()
    expect("15 base64 export", generic("val blob = \"" + encoded_export + "\""))
    wrapped = "\n".join(encoded_export[i:i + 64] for i in range(0, len(encoded_export), 64))
    expect("15 wrapped base64 export", generic(wrapped + "\n"))
    expect("15 ordinary source passes", generic("fun main() {\n    println(\"-\".repeat(300))\n}\n// " + "=" * 250), False)

    # 14: no blanket exemption for this file; the marker works here only
    marked = "x = 1  # owner " + phone + " " + MARKER
    expect("14 marked line skipped in audit.py", generic(marked, SELF), False)
    expect("14 marker ignored elsewhere", generic(marked, "src/x.py"))
    expect("14 unmarked line in audit.py caught", generic("# owner " + phone + " " + ending, SELF))

    # 2 and 10: path rules and values in file names
    for path in ["backup.zip", "a/b.zst", "x.br", "x.lz4", "dump.sql", "docs/private/x.txt",
                 "CLAUDE.md", "sub/AGENTS.md", ".cursorrules", ".claude/settings.json", "a/.claude/x"]:
        expect("2/7 path is blocked: " + path, list(path_rules(path)))
    for path in ["core/src/Main.kt", ".aiexclude", WRAPPER_JAR, "README.md"]:
        expect("2/7 path is allowed: " + path, list(path_rules(path)), False)
    report = Report(None)
    named = report.path_problems("src/jane-" + phone + ".kt")[1]
    expect("10 value in a file name", named)
    expect("10 file name value is not printed", any(tail in p for p in named), False)

    # 2: AI attribution in messages
    tool = "".join(["Cla", "ude"])
    expect("2 AI co-author refused", report.message_problems("m", ("x\n\nCo-Authored-By: " + tool + " <noreply@example.com>\n").encode()))
    expect("2 AI generated line refused", report.message_problems("m", ("x\n\nGenerated with [" + tool + " Code](https://example.com)\n").encode()))
    expect("2 human co-author passes", report.message_problems("m", b"x\n\nCo-Authored-By: Jane Example <jane@example.com>\n"), False)
    expect("2 clean message passes", report.message_problems("m", b"Fix the parser\n\n- handles blank lines\n"), False)
    expect("3 message line starting with - checked", report.message_problems("m", ("Fix\n\n- called " + phone).encode()))

    # 28: grammar
    expect("28 an account ending", any("contains an account ending" in p for p in report.message_problems("m", ending.encode())))

    # 6 and 7: decoding
    expect("6 UTF-16 with BOM is read", decode("x.kt", export.encode("utf-16"))[0])
    for encoding in ("utf-16-le", "utf-16-be"):
        text, problem = decode("src/e.kt", export.encode(encoding))
        expect("6 " + encoding + " export without BOM caught", text is not None and generic(text))
    expect("6 unreadable binary is a problem", decode("x.bin", b"\x00\x01\x02\xff\xfe\x00junk\x00\x00\x00")[1])
    expect("7a NUL after 8000 bytes", decode("x.kt", b"// " + b"a" * 8800 + b"\x00\x01")[1])
    expect("7a compressed data after text", decode("x.kt", b"// " + b"a" * 8800 + b"\n" + zlib.compress(os.urandom(2000)))[1])
    res = "app/src/main/res/drawable/icon.png"
    expect("7b zip renamed to png refused", decode(res, b"PK\x03\x04" + os.urandom(64))[1])
    expect("7b real png passes", decode(res, tiny_png())[1], False)
    expect("7b png outside res is not allowed", decode("x/" + res, tiny_png())[1])
    expect("7b real wrapper jar passes", decode(WRAPPER_JAR, b"PK\x03\x04rest")[1], False)
    expect("7b fake wrapper jar refused", decode(WRAPPER_JAR, b"junk")[1])
    font = "app/src/main/res/font/space_grotesk.ttf"
    # Adding a font is a reviewed change to this file: the set is exactly the one bundled face.
    expect("7c the font allowlist holds exactly the one bundled font", len(ALLOWED_FONTS) != 1, False)
    expect("7c unknown font refused", decode(font, b"\x00\x01\x00\x00" + os.urandom(64))[1])
    expect("7c font outside res/font refused", decode("app/src/main/res/raw/space_grotesk.ttf", b"\x00\x01\x00\x00" + os.urandom(64))[1])
    # The pinned file itself passes, and one changed byte does not.
    pinned = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "res", "font", "space_grotesk.ttf")
    if os.path.exists(pinned):
        with open(pinned, "rb") as fh:
            real = fh.read()
        expect("7c the pinned Space Grotesk passes", decode(font, real)[1], False)
        expect("7c one changed byte is refused", decode(font, real[:-1] + bytes([real[-1] ^ 1]))[1])

    # 25 and 12b: private layer on synthetic data, so this runs in CI too
    fake = PrivateValues()
    other = "".join(["07", "98", "765", "432"])
    owner = " ".join(["0798", "111", "222"])
    add_export(fake, ET.fromstring("".join([
        "<", "smses count=\"1\"><", "sms address=\"", other, "\" body=\"QWE1234RTY Confirmed. Ksh100.00 sent to ",
        "JOHN SAMPLEPERSON ", other, " on 1/1/26. Account ", "XX", "56", "78", " Bal: Ksh123,456.00\" /></smses>"])))
    add_settings(fake, "! comment\n# comment\nown.names: JANE EXAMPLE\nown.airtel.number  " + owner + "\n"
                       "key.secret=abc\\\n    def123\ncorpus.path=ignored\n")
    fake.compile()
    expect("25 settings key: value gives a name entry", "jane example" in fake.names)
    expect("25 settings continuation line", "abcdef123" in fake.exact)
    expect("25 settings key value", NOT_DIGIT.sub("", owner)[1:] in fake.phones)
    for label, text in [("0 + private phone", other), ("+254 + private phone", "+254" + other[1:]),
                        ("private phone with dots", ".".join([other[:4], other[4:7], other[7:]])),
                        ("private ending with stars", "****" + "5678"), ("private name", "paid Jane Example"),
                        ("private ID", "ref qwe1234rty"), ("private balance", "123456.00")]:
        expect("12b/25 " + label, list(fake.findings(text)))
    expect("12b/25 clean text passes", list(fake.findings("nothing private here")), False)
    amounts = PrivateValues()
    add_export(amounts, ET.fromstring("".join([
        "<", "smses count=\"3\"><", "sms address=\"Bank\" body=\"TEST ID KES1234567 debit of KES50000 done\" />",
        "<", "sms address=\"Bank\" body=\"Ksh100.00 sent to EQUITY BANK A/C 9 on 1/1/26\" />",
        "<", "sms address=\"Wallet\" body=\"Ksh100.00 sent to JANE EXAMPLE KCB ", other, " on 1/1/26.\" />",
        "</smses>"])))
    add_settings(amounts, "own.names=JANE BANK\n")
    amounts.compile()
    expect("3 an amount printed without a space is not an ID", "kes50000" in amounts.exact, False)
    expect("3 an ID that starts with a currency code is still an ID", "kes1234567" in amounts.exact)
    expect("4 a bank name is not a person", "equity bank" in amounts.names or "equity" in amounts.names, False)
    expect("4 a person captured next to a bank word is kept", "jane example" in amounts.names)
    expect("4 the owner's own names are kept as given", "jane bank" in amounts.names)
    banks = PrivateValues()
    add_settings(banks, "own.names=EQUITY BANK KENYA LIMITED\n")
    banks.compile()
    expect("4 an owner setting that is only a bank's name is not private", banks.names, False)
    folder = tempfile.mkdtemp(prefix="audit-self-test-")
    try:
        os.makedirs(os.path.join(folder, "docs", "private", "nested"))
        with open(os.path.join(folder, "docs", "private", "nested", "a.xml"), "w") as out:
            out.write("".join(["<", "smses><", "sms address=\"", other, "\" body=\"x\" /></smses>"]))
        expect("25 nested export is read", collect(folder).phones)
        with open(os.path.join(folder, "docs", "private", "notes.txt"), "w") as out:
            out.write("x")
        try:
            collect(folder)
            failures.append("25 unknown private file refused")
        except PrivateDataError:
            pass
    finally:
        shutil.rmtree(folder, ignore_errors=True)

    # 1, 3, 4, 5, 8, 9, 11, 23: Git-level cases in a throwaway repository
    scratch = Scratch()
    try:
        git = scratch.repo

        def history(*revisions):
            r = Report(None)
            scan_commits(r, git, list(revisions) or ["--all"])
            return r.problems

        scratch.write(SELF, "PATTERN = 1  # " + phone + " " + MARKER + "\n")
        scratch.write(FIXTURE_DIR + "fake.xml", export.replace(phone, "Bank"))
        scratch.git("add", "-A")
        first = scratch.commit("Add the audit")
        expect("1 per-file exemptions apply in history", history(), False)
        scratch.write("src/x.kt", "call " + phone + "\n")
        scratch.git("add", "-A")
        second = scratch.commit("Add x")
        found = history(first + ".." + second)
        expect("1 history reports commit, path and line",
               len(found) == 1 and found[0].startswith(f"commit {second[:8]} src/x.kt:1: "))
        scratch.git("rm", "-q", "src/x.kt")
        base = scratch.commit("Remove x")
        scratch.commit("Fix", "- called " + phone)
        expect("3 message line starting with - refused at push", history(base + "..HEAD"))
        mark = scratch.git("rev-parse", "HEAD")
        scratch.commit("Fix", "    called " + phone)
        expect("3 indented message line refused", history(mark + "..HEAD"))
        mark = scratch.git("rev-parse", "HEAD")
        scratch.write("src/n.kt", "val note = \"x\f-" + phone + "\"\n")
        scratch.git("add", "-A")
        scratch.commit("Note")
        scratch.git("rm", "-q", "src/n.kt")
        scratch.commit("Remove note")
        expect("4 value after \\f in a deleted file refused", history(mark + "..HEAD"))
        mark = scratch.git("rev-parse", "HEAD")
        scratch.write("src/export.kt", export.encode("utf-16"))
        scratch.git("add", "-A")
        scratch.commit("Export")
        scratch.git("rm", "-q", "src/export.kt")
        scratch.commit("Remove export")
        expect("5 UTF-16 file added then deleted refused", history(mark + "..HEAD"))
        mark = scratch.git("rev-parse", "HEAD")
        scratch.commit("Work", "Co-Authored-By: " + tool + " <noreply@example.com>")
        expect("2 AI attribution refused in history", history(mark + "..HEAD"))
        mark = scratch.git("rev-parse", "HEAD")
        scratch.commit("Work", extra={"GIT_COMMITTER_NAME": phone})
        found = history(mark + "..HEAD")
        expect("9 committer identity checked", any(" committer: " in p for p in found))
        expect("8 history covers all refs", history("--all"))
        head = scratch.git("rev-parse", "HEAD")
        r = Report(None)
        scan_push(r, git, [f"refs/heads/main {head} refs/heads/jane-{phone} {ZERO}"])
        expect("9 remote ref name checked", any("remote ref" in p for p in r.problems))
        expect("9 ref name value not printed", any(tail in p for p in r.problems), False)
        scratch.git("tag", "-a", "t1", "-m", "paid " + phone, first)
        tag = scratch.git("rev-parse", "t1")
        r = Report(None)
        scan_push(r, git, [f"refs/tags/t1 {tag} refs/tags/t1 {ZERO}"])
        expect("9 annotated tag message checked", any(p.startswith("tag t1 ") for p in r.problems))

        os.symlink("target", os.path.join(scratch.dir, "link"))
        scratch.git("add", "-A")
        scratch.commit("Link")
        os.remove(os.path.join(scratch.dir, "link"))
        scratch.write("link", "call " + phone + "\n")
        scratch.git("add", "-A")
        r = Report(None)
        scan_index(r, git, staged=True)
        expect("11 symlink replaced by a file is checked", any(p.startswith("link:1:") for p in r.problems))
        scratch.git("reset", "-q", "--hard")
        scratch.git("update-index", "--add", "--cacheinfo", f"160000,{head},vendor/sub")
        r = Report(None)
        scan_index(r, git, staged=True)
        expect("23 submodule is exactly one finding", len(r.problems) == 1 and "submodule" in r.problems[0])
        r = Report(None)
        scan_index(r, git, staged=False)
        expect("23 submodule in full scan", any("submodule" in p for p in r.problems))
    finally:
        scratch.close()

    layer = "generic layer only, no private data here"
    if private is not None:
        layer = "generic and private layers"
        sample = next((t for t, k in private.exact.items() if k.startswith("transaction")), None)
        if sample:
            expect("a real ID", list(private.findings("value = " + sample.upper())))
        digits = next((t for t in private.exact if t.isdigit() and len(t) >= 9), None)
        if digits:
            expect("a real number with spaces", list(private.findings(" ".join([digits[:3], digits[3:6], digits[6:]]))))
        if private.phones:
            number = next(iter(private.phones))
            expect("12b a real phone with 0", list(private.findings("call 0" + number)))
            expect("12b a real phone with +254", list(private.findings("+254" + number)))
        if private.names:
            name = next(iter(private.names))
            expect("a real name", list(private.findings("paid to " + name.title() + " today")))
        expect("clean text", list(private.findings("nothing private here")), False)
    for label in failures:
        print("  self-test case failed: " + label)
    print(f"audit self-test ({layer}): {'FAILED' if failures else 'passed'}")
    return 1 if failures else 0


# ---------------------------------------------------------------- entry point

def main(args):
    try:
        private = collect()
    except PrivateDataError as error:
        print(f"audit: {error}. Refusing, to be safe.")
        return 2
    except Exception as error:
        print(f"audit: could not read the private data ({type(error).__name__}). Refusing, to be safe.")
        return 2
    if private.empty():
        private = None
    mode = args[0] if args else None
    if mode == "--self-test":
        try:
            return self_test(private)
        except Exception as error:
            print(f"audit self-test: could not complete ({type(error).__name__}). Refusing, to be safe.")
            return 2
    report = Report(private)
    git = Git(ROOT)
    try:
        if mode is None:
            scope = "all tracked files"
            scan_index(report, git, staged=False)
        elif mode == "--staged":
            scope = "staged changes"
            scan_index(report, git, staged=True)
        elif mode == "--message":
            scope = "commit message"
            if len(args) < 2:
                print("audit: --message needs a file.")
                return 2
            with open(args[1], "rb") as message:
                for text in report.message_problems("commit message", message.read()):
                    report.add(None, "", text)
        elif mode == "--push":
            scope = "what is being pushed"
            scan_push(report, git, sys.stdin.read().split("\n"))
        elif mode == "--history":
            scope = "commit history " + " ".join(args[1:] or ["--all"])
            scan_commits(report, git, args[1:] or ["--all"])
        else:
            print("audit: unknown option. See the top of scripts/audit.py.")
            return 2
    except Exception as error:  # fail closed, and say nothing about the content
        print(f"audit: could not complete ({type(error).__name__}). Refusing, to be safe.")
        return 2
    finally:
        try:
            git.close()
        except Exception:
            pass
    layers = "generic and private checks" if private is not None else "generic checks only, no private data on this machine"
    problems = unique(report.problems)
    note = f"; {report.accepted} accepted finding(s) in commits published before this audit" if report.accepted else ""
    if problems:
        print(f"audit: FAILED on {scope} ({layers}{note})")
        for problem in problems[:60]:
            print("  " + problem)
        if len(problems) > 60:
            print(f"  ...and {len(problems) - 60} more")
        return 1
    print(f"audit: passed on {scope} ({layers}{note})")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
